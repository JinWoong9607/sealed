package com.roqhrcl.sealed.payment;

import com.roqhrcl.common.error.BusinessException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.roqhrcl.sealed.error.SealedErrorCode.IDEMPOTENCY_KEY_CONFLICT;

@Repository
class PaymentRequests {
    private final JdbcTemplate db;

    PaymentRequests(JdbcTemplate db) {
        this.db = db;
    }

    // Fixed-width canonical values avoid dependence on JSON ordering or formatting.
    record Request(long sender, long gift, String key, long amount) {
        byte[] fingerprint() {
            try {
                return MessageDigest.getInstance("SHA-256")
                        .digest(ByteBuffer.allocate(16).putLong(gift).putLong(amount).array());
            } catch (NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    Optional<UUID> replay(Request request) {
        return db.query("""
                SELECT payment_id,fingerprint FROM payment_requests
                WHERE sender_id=? AND idempotency_key=?
                """, (r, i) -> {
            if (!Arrays.equals(request.fingerprint(), r.getBytes("fingerprint"))) {
                throw new BusinessException(IDEMPOTENCY_KEY_CONFLICT);
            }
            return r.getObject("payment_id", UUID.class);
        }, request.sender(), request.key()).stream().findFirst();
    }

    void claim(Request request, UUID id) {
        // A different gift can race on the same sender key. Roll back its attempt before calling PG.
        if (db.update("""
                INSERT INTO payment_requests(sender_id,idempotency_key,fingerprint,payment_id)
                VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """, request.sender(), request.key(), request.fingerprint(), id) == 0) {
            throw new BusinessException(IDEMPOTENCY_KEY_CONFLICT);
        }
    }
}
