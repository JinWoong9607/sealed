package com.roqhrcl.common.outbox;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class DeliveryStore {
    record Claim(long id, UUID token, String topic, String key, String body, int attempts, String traceId) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final long leaseMs;

    DeliveryStore(JdbcTemplate db, TransactionTemplate template, long leaseMs) {
        this.db = db;
        tx = new TransactionTemplate(template.getTransactionManager());
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.leaseMs = leaseMs;
    }

    List<Claim> claim(int limit) {
        return tx.execute(s -> {
            db.update("""
                UPDATE outbox SET status='PENDING', claim_token=NULL, claimed_at=NULL, lease_until=NULL
                WHERE id IN (SELECT id FROM outbox WHERE status='CLAIMED' AND lease_until<=statement_timestamp()
                             ORDER BY lease_until,id LIMIT ? FOR UPDATE SKIP LOCKED)
                """, limit);
            return db.query("""
                WITH candidates AS (
                    SELECT o.id FROM outbox o
                    WHERE o.status='PENDING' AND o.next_attempt_at<=statement_timestamp()
                      AND NOT EXISTS (
                        SELECT 1 FROM outbox p WHERE p.topic=o.topic AND p.aggregate_id=o.aggregate_id
                        AND p.status IN ('PENDING','CLAIMED')
                        AND p.aggregate_sequence < o.aggregate_sequence)
                      AND NOT EXISTS (
                        SELECT 1 FROM outbox c WHERE c.topic=o.topic AND c.aggregate_id=o.aggregate_id
                        AND c.status='CLAIMED')
                    ORDER BY o.next_attempt_at,o.id LIMIT ? FOR UPDATE OF o SKIP LOCKED
                )
                UPDATE outbox o SET status='CLAIMED',claim_token=gen_random_uuid(),
                    claimed_at=statement_timestamp(),lease_until=statement_timestamp()+? * interval '1 millisecond'
                FROM candidates WHERE o.id=candidates.id
                RETURNING o.id,o.claim_token,o.topic,o.aggregate_id,o.payload::text,o.attempts,o.trace_id
                """, (r,i) -> new Claim(r.getLong(1),r.getObject(2,UUID.class),r.getString(3),
                        r.getString(4),r.getString(5),r.getInt(6),r.getString(7)),limit,leaseMs);
        });
    }

    boolean finish(Claim claim, OutboxStatus state, String error, long delayMs) {
        String name = state.name();
        return tx.execute(s -> db.update("""
            UPDATE outbox SET status=?, attempts=attempts+1, last_error=?,
                claimed_at=NULL, lease_until=NULL, claim_token=NULL,
                published_at=CASE WHEN ?='PUBLISHED' THEN clock_timestamp() END,
                quarantined_at=CASE WHEN ?='QUARANTINED' THEN clock_timestamp() END,
                last_failed_at=CASE WHEN ?='PUBLISHED' THEN last_failed_at ELSE clock_timestamp() END,
                next_attempt_at=CASE WHEN ?='PENDING' THEN clock_timestamp()+? * interval '1 millisecond'
                                     ELSE next_attempt_at END
            WHERE id=? AND status='CLAIMED' AND claim_token=?
            """, name,error,name,name,name,name,delayMs,claim.id(),claim.token()) == 1);
    }
}
