package com.roqhrcl.sealed.reveal;

import com.roqhrcl.common.event.SealedGiftRevealed;
import com.roqhrcl.common.outbox.OutboxWriter;
import com.roqhrcl.common.kafka.SealedTopics;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class RevealWorker implements Runnable {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final OutboxWriter outbox;
    private final int batchSize;

    public RevealWorker(JdbcTemplate db, TransactionTemplate tx, OutboxWriter outbox,
                        @Value("${reveal.batch-size:${outbox.relay.batch-size:100}}") int batchSize) {
        if (batchSize < 1) throw new IllegalArgumentException("reveal.batch-size must be positive");
        this.db = db;
        this.tx = tx;
        this.outbox = outbox;
        this.batchSize = batchSize;
    }

    @Override
    public void run() {
        tx.executeWithoutResult(status -> {
            var gifts = db.query("""
                    SELECT id, recipient_id, reveal_at FROM sealed_gifts
                    WHERE NOT payment_pending AND canceled_at IS NULL AND reveal_event_recorded_at IS NULL
                      AND reveal_at <= statement_timestamp()
                    ORDER BY reveal_at, id LIMIT ? FOR UPDATE SKIP LOCKED
                    """, (rs, n) -> new SealedGiftRevealed(rs.getLong("id"), rs.getLong("recipient_id"),
                    rs.getTimestamp("reveal_at").toInstant()), batchSize);
            gifts.forEach(this::record);
        });
    }

    // Recheck eligibility under the lock and roll back the entire batch on any mismatch.
    private void record(SealedGiftRevealed gift) {
        outbox.write(SealedTopics.SEALED_EVENTS, gift.envelope(), 2);
        int updated = db.update("""
                UPDATE sealed_gifts SET reveal_event_recorded_at = clock_timestamp()
                WHERE id = ? AND NOT payment_pending AND canceled_at IS NULL AND reveal_event_recorded_at IS NULL
                  AND reveal_at <= statement_timestamp()
                """, gift.giftId());
        if (updated != 1) throw new IllegalStateException("Lost reveal eligibility");
    }
}
