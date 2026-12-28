package com.roqhrcl.sealed.gift;

import com.roqhrcl.common.error.BusinessException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import static com.roqhrcl.sealed.error.SealedErrorCode.SEALED_NOT_FOUND;

@Repository
class GiftRepository {
    private final JdbcTemplate db;

    GiftRepository(JdbcTemplate db) {
        this.db = db;
    }

    record Existing(long id, String hash) {}

    Optional<Long> insert(long sender, String key, String hash, ScheduleGift gift) {
        return db.queryForList("""
                WITH request AS MATERIALIZED (SELECT clock_timestamp() AS at_time)
                INSERT INTO sealed_gifts
                    (sender_id, recipient_id, title, content, reveal_at, created_at, idempotency_key, request_hash, payment_pending)
                SELECT ?, ?, ?, ?, ?, at_time, ?, ?, true FROM request WHERE at_time < ?
                ON CONFLICT (sender_id, idempotency_key) DO NOTHING
                RETURNING id
                """, Long.class, sender, gift.recipientId(), gift.title(), gift.content(),
                Timestamp.from(gift.revealAt()), key, hash, Timestamp.from(gift.revealAt()))
                .stream().findFirst();
    }

    Optional<Existing> existing(long sender, String key) {
        return db.query("""
                SELECT id, request_hash FROM sealed_gifts WHERE sender_id = ? AND idempotency_key = ?
                """, (rs, n) -> new Existing(rs.getLong(1), rs.getString(2)), sender, key)
                .stream().findFirst();
    }

    // Lock first. A waiter must evaluate the deadline after acquiring the row.
    boolean cancel(long id, long sender) {
        return db.update("""
                WITH locked AS MATERIALIZED (
                    SELECT id FROM sealed_gifts
                    WHERE id = ? AND sender_id = ? AND canceled_at IS NULL FOR UPDATE
                ), decision AS MATERIALIZED (
                    SELECT id, clock_timestamp() AS at_time FROM locked
                )
                UPDATE sealed_gifts g SET canceled_at = d.at_time
                FROM decision d WHERE g.id = d.id AND g.canceled_at IS NULL AND g.reveal_at > d.at_time
                """, id, sender) == 1;
    }

    // cancel() already owns the gift lock. A concurrent approval must see canceled_at.
    boolean cancelReservation(long id) {
        if (db.queryForObject("SELECT payment_pending FROM sealed_gifts WHERE id=?", Boolean.class, id)) {
            return false;
        }
        db.update("""
                UPDATE payments SET status='REFUND_PENDING', updated_at=clock_timestamp()
                WHERE gift_id=? AND status='PAID'
                """, id);
        return true;
    }

    boolean alreadyCanceled(long id, long sender) {
        return db.queryForList("SELECT canceled_at IS NOT NULL FROM sealed_gifts WHERE id = ? AND sender_id = ?",
                Boolean.class, id, sender).stream().findFirst()
                .orElseThrow(() -> new BusinessException(SEALED_NOT_FOUND));
    }

    private static final String METADATA = """
            SELECT id, sender_id, recipient_id, title, created_at, reveal_at,
                   CASE WHEN canceled_at IS NOT NULL THEN 'CANCELED'
                        WHEN payment_pending THEN 'PAYMENT_PENDING'
                        WHEN reveal_at <= statement_timestamp() THEN 'REVEALED'
                        ELSE 'SCHEDULED' END AS status
            """;

    private static final RowMapper<GiftSummaryResponse> SUMMARY = (rs, n) -> new GiftSummaryResponse(
            rs.getLong("id"), rs.getLong("sender_id"), rs.getLong("recipient_id"),
            rs.getString("title"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("reveal_at").toInstant(), GiftDetailResponse.Status.valueOf(rs.getString("status")));

    private static final RowMapper<GiftDetailResponse> DETAIL = (rs, n) -> {
        var row = SUMMARY.mapRow(rs, n);
        return new GiftDetailResponse(row.id(), row.senderId(), row.recipientId(), row.title(),
                row.createdAt(), row.revealAt(), row.status(), rs.getString("visible_content"));
    };

    GiftDetailResponse detail(long id, long viewer) {
        // READ COMMITTED takes a fresh snapshot for the second statement. Never project
        // the content or decide visibility from the snapshot taken before waiting.
        var locked = db.queryForList("""
                SELECT id FROM sealed_gifts WHERE id = ? AND (sender_id = ? OR (recipient_id = ? AND NOT payment_pending))
                FOR SHARE
                """, Long.class, id, viewer, viewer);
        if (locked.isEmpty()) throw new BusinessException(SEALED_NOT_FOUND);
        return db.query(METADATA + """
                , CASE WHEN sender_id = ? OR (NOT payment_pending AND canceled_at IS NULL AND reveal_at <= statement_timestamp())
                       THEN content END AS visible_content
                FROM sealed_gifts WHERE id = ? AND (sender_id = ? OR (recipient_id = ? AND NOT payment_pending))
                """, DETAIL, viewer, id, viewer, viewer).stream().findFirst()
                .orElseThrow(() -> new BusinessException(SEALED_NOT_FOUND));
    }

    List<GiftSummaryResponse> list(long viewer, boolean sent, Instant before, Long beforeId, int limit) {
        String role = sent ? "sender_id" : "recipient_id";
        String query = METADATA + " FROM sealed_gifts WHERE " + role + " = ?" + (sent ? "" : " AND NOT payment_pending");
        String order = " ORDER BY created_at DESC, id DESC LIMIT ?";
        if (before == null) return db.query(query + order, SUMMARY, viewer, limit);
        return db.query(query + " AND (created_at, id) < (?, ?)" + order,
                SUMMARY, viewer, Timestamp.from(before), beforeId, limit);
    }
}
