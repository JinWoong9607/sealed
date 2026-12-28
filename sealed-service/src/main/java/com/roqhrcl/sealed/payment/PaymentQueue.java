package com.roqhrcl.sealed.payment;

import com.roqhrcl.common.error.BusinessException;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import static com.roqhrcl.sealed.error.SealedErrorCode.*;

@Service
class PaymentQueue {
    record Entry(String status, Long rank, String token) {}

    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final List<String> keys;
    private final int capacity, slots;
    private final long waitMs, admitMs;
    private final DefaultRedisScript<String> script = new DefaultRedisScript<>();

    PaymentQueue(JdbcTemplate db, StringRedisTemplate redis,
                 @Value("${payment.queue.prefix:payment-queue:}") String prefix,
                 @Value("${payment.queue.capacity:100}") int capacity,
                 @Value("${payment.queue.slots:1}") int slots,
                 @Value("${payment.queue.wait-ms:60000}") long waitMs,
                 @Value("${payment.queue.admit-ms:30000}") long admitMs) {
        if (slots < 1 || capacity < slots || waitMs < 1 || admitMs < 1)
            throw new IllegalArgumentException("payment.queue");
        script.setLocation(new ClassPathResource("payment-queue.lua"));
        script.setResultType(String.class);
        this.db = db;
        this.redis = redis;
        this.capacity = capacity;
        this.slots = slots;
        this.waitMs = waitMs;
        this.admitMs = admitMs;
        keys = List.of("waiting", "expiry", "active", "tokens", "sequence", "owners").stream()
                .map(prefix::concat).toList();
    }

    private String lua(String op, String member, String token) {
        return redis.execute(script, keys, op, member, token, String.valueOf(capacity),
                String.valueOf(slots), String.valueOf(waitMs), String.valueOf(admitMs));
    }

    private String execute(String op, String member, String token) {
        try {
            for (int attempt = 0; attempt <= capacity; attempt++) {
                String result = lua(op, member, token);
                if (!result.startsWith("expired:")) return result;
                var parts = result.split(":");
                revoke(Long.parseLong(parts[1]), parts[2]);
                lua("release", parts[1], parts[2]);
                if (op.equals("leave") && member.equals(parts[1])) return "OK";
            }
            throw new BusinessException(QUEUE_UNAVAILABLE);
        } catch (DataAccessException unavailable) {
            throw new BusinessException(QUEUE_UNAVAILABLE);
        }
    }

    private void checkOwner(long sender, long gift, boolean joining) {
        var eligible = db.queryForList("""
                SELECT payment_pending AND canceled_at IS NULL AND reveal_at>clock_timestamp()
                AND NOT EXISTS (SELECT 1 FROM payments WHERE gift_id=? AND status <> 'FAILED')
                FROM sealed_gifts WHERE id=? AND sender_id=?
                """, Boolean.class, gift, gift, sender);
        if (eligible.isEmpty()) throw new BusinessException(SEALED_NOT_FOUND);
        if (joining && !eligible.get(0)) throw new BusinessException(PAYMENT_CONFLICT);
    }

    Entry enter(long sender, long gift, boolean join) {
        String member = Long.toString(gift);
        String owner = Long.toString(sender);
        String value;
        if (join) {
            checkOwner(sender, gift, true);
            var expired = db.queryForList("""
                    DELETE FROM payment_admissions WHERE gift_id=? AND expires_at<=clock_timestamp()
                    RETURNING token::text
                    """, String.class, gift);
            expired.forEach(old -> execute("release", member, old));
            if ("FULL".equals(execute("join", member, owner))) throw new BusinessException(QUEUE_FULL);
            promote();
            value = execute("get", member, "");
        } else {
            value = execute("poll", member, owner);
            if ("UNVERIFIED".equals(value)) {
                checkOwner(sender, gift, false);
                promote();
                value = execute("get", member, "");
            } else if ("PROMOTE".equals(value)) {
                promote();
                value = execute("get", member, "");
            }
        }
        if ("NONE".equals(value)) throw new BusinessException(PAYMENT_CONFLICT);
        if (!value.contains("-")) return new Entry("WAITING", Long.valueOf(value), null);
        if (!valid(gift, value)) {
            // A concurrent poll may observe the Lua promotion before the promoting worker commits.
            register(member, value);
            if (!valid(gift, value)) throw new BusinessException(PAYMENT_CONFLICT);
        }
        return new Entry("ADMITTED", null, value);
    }

    private boolean valid(long gift, String token) {
        return !db.queryForList("""
                SELECT gift_id FROM payment_admissions WHERE gift_id=? AND token=? AND NOT consumed
                AND expires_at>clock_timestamp()
                """, Long.class, gift, UUID.fromString(token)).isEmpty();
    }

    private boolean registered(long gift, UUID token) {
        return !db.queryForList("""
                SELECT gift_id FROM payment_admissions WHERE gift_id=? AND token=?
                AND (consumed OR expires_at>clock_timestamp())
                """, Long.class, gift, token).isEmpty();
    }

    void promote() {
        for (int i = 0; i < capacity; i++) {
            String token = UUID.randomUUID().toString();
            String head = execute("promote", "", token);
            if ("NONE".equals(head)) return;
            register(head, token);
        }
    }

    private void revoke(long gift, String token) {
        db.update("DELETE FROM payment_admissions WHERE gift_id=? AND token=? AND NOT consumed",
                gift, UUID.fromString(token));
    }

    private int insertAdmission(long gift, UUID token, long remaining) {
        return db.update("""
                INSERT INTO payment_admissions(gift_id,token,expires_at)
                SELECT id,?,clock_timestamp()+? * interval '1 millisecond' FROM sealed_gifts
                WHERE id=? AND payment_pending AND canceled_at IS NULL AND reveal_at>clock_timestamp()
                AND NOT EXISTS (SELECT 1 FROM payments WHERE gift_id=? AND status <> 'FAILED')
                ON CONFLICT DO NOTHING
                """, token, remaining, gift, gift);
    }

    private int replaceStaleAdmission(long gift, UUID token, long remaining) {
        return db.update("""
                UPDATE payment_admissions
                SET token=?,expires_at=clock_timestamp()+? * interval '1 millisecond',consumed=false
                WHERE gift_id=? AND token <> ?
                  AND (consumed OR expires_at<=clock_timestamp())
                  AND EXISTS (
                      SELECT 1 FROM sealed_gifts
                      WHERE id=? AND payment_pending AND canceled_at IS NULL AND reveal_at>clock_timestamp()
                        AND NOT EXISTS (SELECT 1 FROM payments WHERE gift_id=? AND status <> 'FAILED')
                  )
                """, token, remaining, gift, token, gift, gift);
    }

    private boolean persistAdmission(long gift, UUID token, long remaining) {
        if (insertAdmission(gift, token, remaining) > 0 || registered(gift, token)) return true;
        if (replaceStaleAdmission(gift, token, remaining) > 0 || registered(gift, token)) return true;
        return insertAdmission(gift, token, remaining) > 0 || registered(gift, token);
    }

    private void register(String member, String token) {
        long gift = Long.parseLong(member);
        UUID tokenId = UUID.fromString(token);
        try {
            long remaining = Long.parseLong(execute("remaining", member, token));
            if (remaining == 0) return;
            if (!persistAdmission(gift, tokenId, remaining)) execute("release", member, token);
        } catch (DataAccessException failed) {
            execute("release", member, token);
            throw new BusinessException(QUEUE_UNAVAILABLE);
        }
        if ("0".equals(execute("remaining", member, token))) revoke(gift, token);
    }

    void leave(long sender, long gift) {
        checkOwner(sender, gift, false);
        execute("leave", Long.toString(gift), "");
        promote();
    }

    void complete(long gift, String token) {
        try {
            execute("release", Long.toString(gift), token);
            promote();
        } catch (BusinessException | DataAccessException unavailable) {
            // The payment is durable. Expiry recovers the slot after Redis returns.
        }
    }
}
