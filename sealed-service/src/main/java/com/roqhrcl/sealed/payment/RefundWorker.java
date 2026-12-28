package com.roqhrcl.sealed.payment;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class RefundWorker {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RefundWorker.class);
    private final JdbcTemplate db;
    private final PaymentGateway pg;
    private final int batch;

    RefundWorker(JdbcTemplate db, PaymentGateway pg,
                 @Value("${payment.refund.batch-size:${payment.reconcile.batch-size:100}}") int batch) {
        if (batch < 1) throw new IllegalArgumentException("payment.refund.batch-size");
        this.db = db;
        this.pg = pg;
        this.batch = batch;
    }

    public void run() {
        record Attempt(UUID id, long amount) {}
        var pending = db.query("""
                SELECT id,amount FROM payments WHERE status='REFUND_PENDING'
                ORDER BY updated_at,id LIMIT ?
                """, (r, i) -> new Attempt(r.getObject(1, UUID.class), r.getLong(2)), batch);
        for (var attempt : pending) {
            try {
                // Rotate retries before the independent PG commit, even on a lost response.
                if (db.update("""
                        UPDATE payments SET updated_at=clock_timestamp()
                        WHERE id=? AND status='REFUND_PENDING'
                        """, attempt.id()) == 1 && pg.refund(attempt.id(), attempt.amount())) {
                    db.update("""
                            UPDATE payments SET status='REFUNDED',updated_at=clock_timestamp()
                            WHERE id=? AND status='REFUND_PENDING'
                            """, attempt.id());
                }
            } catch (DataAccessException failure) {
                log.warn("REFUND_RETRY {}", attempt.id());
            }
        }
    }
}
