package com.roqhrcl.sealed.payment;

import com.roqhrcl.common.error.BusinessException;
import com.roqhrcl.common.event.EventEnvelope;
import com.roqhrcl.common.outbox.OutboxWriter;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.roqhrcl.common.kafka.SealedTopics.SEALED_EVENTS;
import static com.roqhrcl.sealed.error.SealedErrorCode.*;
import static com.roqhrcl.sealed.payment.PaymentStatus.*;

@Service
class PaymentStore {
    private final JdbcTemplate db;
    private final OutboxWriter outbox;
    private final PaymentRequests requests;
    private final long price;

    PaymentStore(JdbcTemplate db, OutboxWriter outbox, PaymentRequests requests,
                 @Value("${payment.amount:0}") long price) {
        this.db = db;
        this.outbox = outbox;
        this.price = price;
        this.requests = requests;
    }

    record Start(Payment payment, boolean created) {}

    @Transactional
    public Start reserve(long sender, long gift, String key, long amount, String token) {
        if (db.queryForList("SELECT id FROM sealed_gifts WHERE id=? AND sender_id=? FOR UPDATE",
                Long.class, gift, sender).isEmpty()) throw new BusinessException(SEALED_NOT_FOUND);
        var request = new PaymentRequests.Request(sender, gift, key, amount);
        var prior = requests.replay(request);
        if (prior.isPresent()) return new Start(current(prior.get()), false);
        if (price <= 0) throw new BusinessException(PAYMENT_UNAVAILABLE);
        if (amount != price) throw new BusinessException(INVALID_PAYMENT);
        UUID id = UUID.randomUUID();
        int inserted = db.update("""
                INSERT INTO payments(id,gift_id,idempotency_key,amount,status)
                SELECT ?,id,?,?,'PROCESSING' FROM sealed_gifts
                WHERE id=? AND payment_pending AND canceled_at IS NULL AND reveal_at>clock_timestamp()
                ON CONFLICT DO NOTHING
                """, id, key, price, gift);
        if (inserted == 0) throw new BusinessException(PAYMENT_CONFLICT);
        if (db.update("""
                UPDATE payment_admissions SET consumed=true
                WHERE gift_id=? AND token::text=? AND NOT consumed AND expires_at>clock_timestamp()
                """, gift, token) != 1) throw new BusinessException(ADMISSION_REQUIRED);
        requests.claim(request, id);
        return new Start(new Payment(id, gift, price, PROCESSING), true);
    }

    private static Payment map(ResultSet r, int index) throws SQLException {
        return new Payment(r.getObject("id", UUID.class), r.getLong("gift_id"),
                r.getLong("amount"), PaymentStatus.valueOf(r.getString("status")));
    }

    Optional<Payment> find(long sender, long gift, String key) {
        return db.query("""
                SELECT p.* FROM payments p JOIN sealed_gifts g ON p.gift_id=g.id
                WHERE g.sender_id=? AND g.id=? AND p.idempotency_key=?
                """, PaymentStore::map, sender, gift, key).stream().findFirst();
    }

    List<Payment> unresolved(int batch) {
        return db.query("""
                SELECT * FROM payments WHERE status IN ('UNKNOWN','PROCESSING')
                ORDER BY updated_at,id LIMIT ?
                """, PaymentStore::map, batch);
    }

    private Payment current(UUID id) {
        return db.queryForObject("SELECT * FROM payments WHERE id=?", PaymentStore::map, id);
    }

    @Transactional
    public Payment finish(Payment attempt, PaymentStatus outcome) {
        long gift = attempt.giftId();
        // Use the same lock order as cancellation and evaluate the deadline after waiting.
        db.queryForObject("SELECT id FROM sealed_gifts WHERE id=? FOR UPDATE", Long.class, gift);
        Payment payment = current(attempt.id());
        if (!payment.unresolved()) return payment;
        if (outcome == PAID && db.update("""
                UPDATE sealed_gifts SET payment_pending=false
                WHERE id=? AND payment_pending AND canceled_at IS NULL AND reveal_at>clock_timestamp()
                """, gift) == 0) outcome = REFUND_PENDING;

        if (payment.status() != outcome && !payment.status().canTransitionTo(outcome)) {
            throw new IllegalStateException("Invalid payment transition");
        }
        if (db.update("""
                UPDATE payments SET status=?,updated_at=clock_timestamp()
                WHERE id=? AND status=?
                """, outcome.name(), payment.id(), payment.status().name()) != 1) {
            throw new IllegalStateException("Lost payment transition");
        }
        if (outcome == PAID) {
            outbox.write(SEALED_EVENTS, EventEnvelope.of("SealedGiftScheduled", 1,
                    Long.toString(gift), Map.of("giftId", gift)), 1);
        }
        return new Payment(payment.id(), gift, payment.amount(), outcome);
    }
}
