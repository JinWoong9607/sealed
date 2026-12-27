package com.roqhrcl.sealed.payment;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.roqhrcl.sealed.payment.PaymentStatus.*;

@Component
@Transactional(propagation = Propagation.NEVER)
class MockPgAdapter implements PaymentGateway {
    enum Mode { APPROVE, DECLINE, TIMEOUT, ERROR }

    private final JdbcTemplate db;
    private final Environment env;
    private final long timeoutMs;

    MockPgAdapter(JdbcTemplate db, Environment env, @Value("${payment.pg.timeout-ms:1000}") long timeoutMs) {
        if (timeoutMs < 1) throw new IllegalArgumentException("payment.pg.timeout-ms");
        this.db = db;
        this.env = env;
        this.timeoutMs = timeoutMs;
    }

    @Override
    public PaymentStatus charge(UUID id, long amount) {
        Mode mode = env.getProperty("payment.pg.mode", Mode.class, Mode.APPROVE);
        // Simulate a lost response after the provider committed its own decision.
        int inserted = db.update("""
                INSERT INTO mock_pg_receipts(payment_id,amount,outcome) VALUES (?,?,?)
                ON CONFLICT (payment_id) DO NOTHING
                """, id, amount, mode == Mode.DECLINE || mode == Mode.ERROR ? "FAILED" : "PAID");
        if (inserted == 1 && mode == Mode.ERROR) return UNKNOWN;
        if (inserted == 1 && mode == Mode.TIMEOUT) {
            try {
                Thread.sleep(timeoutMs);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return UNKNOWN;
        }
        return lookup(id, amount);
    }

    @Override
    public boolean refund(UUID id, long amount) {
        if (lookup(id, amount) != PAID) return false;
        db.update("INSERT INTO mock_pg_refunds(payment_id) VALUES (?) ON CONFLICT DO NOTHING", id);
        return true;
    }

    @Override
    public PaymentStatus lookup(UUID id, long amount) {
        return db.query("SELECT amount,outcome FROM mock_pg_receipts WHERE payment_id=?", (r, i) -> {
            if (r.getLong(1) != amount) throw new IllegalArgumentException("PG amount mismatch");
            return PaymentStatus.valueOf(r.getString(2));
        }, id).stream().findFirst().orElse(UNKNOWN);
    }
}
