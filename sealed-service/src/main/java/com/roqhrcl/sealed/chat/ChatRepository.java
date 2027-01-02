package com.roqhrcl.sealed.chat;

import com.roqhrcl.common.error.BusinessException;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import static com.roqhrcl.sealed.error.SealedErrorCode.CHAT_LOCK_TIMEOUT;

@Repository
class ChatRepository {
    private static final Logger log = LoggerFactory.getLogger(ChatRepository.class);
    private static final String PG_LOCK_NOT_AVAILABLE = "55P03";
    private static final String PG_DEADLOCK_DETECTED = "40P01";

    private static final RowMapper<ChatRoomResponse> ROOM_MAPPER = (rs, n) -> new ChatRoomResponse(
            rs.getLong("id"),
            rs.getLong("gift_id"),
            rs.getLong("last_seq"),
            rs.getLong("last_read_seq"),
            rs.getLong("unread_count"),
            rs.getTimestamp("created_at").toInstant()
    );

    private static final RowMapper<ChatMessageResponse> MESSAGE_MAPPER = (rs, n) -> new ChatMessageResponse(
            rs.getLong("id"),
            rs.getLong("room_id"),
            rs.getLong("seq"),
            rs.getLong("sender_id"),
            rs.getString("client_msg_id"),
            rs.getString("content"),
            rs.getTimestamp("created_at").toInstant()
    );

    record Participants(long senderId, long recipientId) {
        boolean includes(long userId) {
            return senderId == userId || recipientId == userId;
        }
    }

    record RoomAccess(long senderId, long recipientId, long lastSeq) {
        boolean includes(long userId) {
            return senderId == userId || recipientId == userId;
        }
    }

    private final JdbcTemplate db;
    private final long lockTimeoutMs;

    ChatRepository(
            JdbcTemplate db,
            @Value("${chat.db.lock-timeout-ms:2000}") long lockTimeoutMs
    ) {
        if (lockTimeoutMs < 1) {
            throw new IllegalArgumentException("chat.db.lock-timeout-ms");
        }
        this.db = db;
        this.lockTimeoutMs = lockTimeoutMs;
    }

    Optional<Participants> findGiftParticipants(long giftId) {
        return db.query(
                "SELECT sender_id, recipient_id FROM sealed_gifts WHERE id = ?",
                (rs, n) -> new Participants(rs.getLong("sender_id"), rs.getLong("recipient_id")),
                giftId
        ).stream().findFirst();
    }

    Optional<Participants> findRoomParticipants(long roomId) {
        return db.query("""
                SELECT g.sender_id, g.recipient_id
                FROM chat_rooms r
                JOIN sealed_gifts g ON g.id = r.gift_id
                WHERE r.id = ?
                """,
                (rs, n) -> new Participants(rs.getLong("sender_id"), rs.getLong("recipient_id")),
                roomId
        ).stream().findFirst();
    }

    Optional<RoomAccess> findRoomAccess(long roomId) {
        return db.query("""
                SELECT g.sender_id, g.recipient_id, r.last_seq
                FROM chat_rooms r
                JOIN sealed_gifts g ON g.id = r.gift_id
                WHERE r.id = ?
                """,
                (rs, n) -> new RoomAccess(rs.getLong("sender_id"), rs.getLong("recipient_id"), rs.getLong("last_seq")),
                roomId
        ).stream().findFirst();
    }

    ChatRoomResponse getOrCreateRoom(long giftId, long userId) {
        db.update("""
                INSERT INTO chat_rooms (gift_id)
                VALUES (?)
                ON CONFLICT (gift_id) DO NOTHING
                """, giftId);
        return db.queryForObject("""
                SELECT r.id, r.gift_id, r.last_seq,
                       COALESCE(c.last_read_seq, 0) AS last_read_seq,
                       GREATEST(r.last_seq - COALESCE(c.last_read_seq, 0), 0) AS unread_count,
                       r.created_at
                FROM chat_rooms r
                LEFT JOIN chat_read_cursors c ON c.room_id = r.id AND c.user_id = ?
                WHERE r.gift_id = ?
                """, ROOM_MAPPER, userId, giftId);
    }

    Optional<ChatMessageResponse> findByIdempotencyKey(long roomId, long senderId, String clientMsgId) {
        return db.query("""
                SELECT id, room_id, seq, sender_id, client_msg_id, content, created_at
                FROM chat_messages
                WHERE room_id = ? AND sender_id = ? AND client_msg_id = ?
                """, MESSAGE_MAPPER, roomId, senderId, clientMsgId).stream().findFirst();
    }

    // Serializes concurrent writers per room in PostgreSQL so an idempotency re-check sees
    // the fresh READ COMMITTED snapshot before advancing last_seq, preventing sequence gaps.
    // SET LOCAL lock_timeout bounds Hot Room lock wait time to fail fast with HTTP 503.
    boolean lockRoom(long roomId) {
        db.execute("SET LOCAL lock_timeout = '" + lockTimeoutMs + "ms'");
        try {
            return !db.queryForList("SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE", Long.class, roomId).isEmpty();
        } catch (DataAccessException error) {
            String sqlState = extractSqlState(error);
            if (error instanceof PessimisticLockingFailureException || PG_LOCK_NOT_AVAILABLE.equals(sqlState)) {
                boolean deadlock = PG_DEADLOCK_DETECTED.equals(sqlState);
                // Log only safe metadata (never exception detail or chat content) to distinguish 55P03 vs 40P01.
                log.warn("{} roomId={} sqlState={} exception={}",
                        deadlock ? "CHAT_LOCK_DEADLOCK" : "CHAT_LOCK_TIMEOUT",
                        roomId, sqlState, error.getClass().getSimpleName());
                throw new BusinessException(CHAT_LOCK_TIMEOUT);
            }
            throw error;
        }
    }

    long nextSequence(long roomId) {
        return db.queryForObject(
                "UPDATE chat_rooms SET last_seq = last_seq + 1 WHERE id = ? RETURNING last_seq",
                Long.class, roomId);
    }

    ChatMessageResponse insertMessage(long roomId, long seq, long senderId, String clientMsgId, String content) {
        return db.queryForObject("""
                INSERT INTO chat_messages (room_id, seq, sender_id, client_msg_id, content)
                VALUES (?, ?, ?, ?, ?)
                RETURNING id, room_id, seq, sender_id, client_msg_id, content, created_at
                """, MESSAGE_MAPPER, roomId, seq, senderId, clientMsgId, content);
    }

    long upsertReadCursor(long roomId, long userId, long lastReadSeq) {
        return db.queryForObject("""
                INSERT INTO chat_read_cursors (room_id, user_id, last_read_seq, updated_at)
                VALUES (?, ?, ?, clock_timestamp())
                ON CONFLICT (room_id, user_id) DO UPDATE
                SET last_read_seq = GREATEST(chat_read_cursors.last_read_seq, EXCLUDED.last_read_seq),
                    updated_at = clock_timestamp()
                RETURNING last_read_seq
                """, Long.class, roomId, userId, lastReadSeq);
    }

    List<ChatMessageResponse> findAfterSeq(long roomId, long afterSeq, int limit) {
        return db.query("""
                SELECT id, room_id, seq, sender_id, client_msg_id, content, created_at
                FROM chat_messages
                WHERE room_id = ? AND seq > ?
                ORDER BY seq ASC
                LIMIT ?
                """, MESSAGE_MAPPER, roomId, afterSeq, limit);
    }

    List<ChatMessageResponse> findLatestAscending(long roomId, int limit) {
        return db.query("""
                SELECT id, room_id, seq, sender_id, client_msg_id, content, created_at
                FROM (
                    SELECT id, room_id, seq, sender_id, client_msg_id, content, created_at
                    FROM chat_messages
                    WHERE room_id = ?
                    ORDER BY seq DESC
                    LIMIT ?
                ) recent
                ORDER BY seq ASC
                """, MESSAGE_MAPPER, roomId, limit);
    }

    private static String extractSqlState(DataAccessException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().matches("[0-9A-Z]{5}")) {
                return sql.getSQLState();
            }
        }
        return "unknown";
    }
}
