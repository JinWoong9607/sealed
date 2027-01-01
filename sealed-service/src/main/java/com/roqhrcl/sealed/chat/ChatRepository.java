package com.roqhrcl.sealed.chat;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class ChatRepository {
    private static final RowMapper<ChatRoomResponse> ROOM_MAPPER = (rs, n) -> new ChatRoomResponse(
            rs.getLong("id"),
            rs.getLong("gift_id"),
            rs.getLong("last_seq"),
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

    private final JdbcTemplate db;

    ChatRepository(JdbcTemplate db) {
        this.db = db;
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

    ChatRoomResponse getOrCreateRoom(long giftId) {
        db.update("""
                INSERT INTO chat_rooms (gift_id)
                VALUES (?)
                ON CONFLICT (gift_id) DO NOTHING
                """, giftId);
        return db.queryForObject("""
                SELECT id, gift_id, last_seq, created_at
                FROM chat_rooms
                WHERE gift_id = ?
                """, ROOM_MAPPER, giftId);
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
    boolean lockRoom(long roomId) {
        return !db.queryForList("SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE", Long.class, roomId).isEmpty();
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
}
