package com.roqhrcl.sealed;

import com.roqhrcl.common.outbox.OutboxWriter;
import com.roqhrcl.sealed.reveal.RevealWorker;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"outbox.relay.enabled=false", "reveal.enabled=false", "reveal.batch-size=1"})
@Import(TestcontainersConfiguration.class)
class RevealSchedulerTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired OutboxWriter outbox;

    @Autowired RevealWorker first;

    Runnable worker() {
        return new RevealWorker(db, tx, outbox, 1);
    }

    @BeforeEach
    void reset() {
        db.update("DELETE FROM sealed_gifts");
        db.update("DELETE FROM outbox");
    }

    long overdue(String key) {
        return db.queryForObject("""
                INSERT INTO sealed_gifts(sender_id,recipient_id,title,content,reveal_at,created_at,idempotency_key,request_hash)
                VALUES (1,2,'private-title','private-text',now()-interval '1 month',now()-interval '2 months',?,'x')
                RETURNING id
                """, Long.class, key);
    }

    @Test
    void migratesPendingIndex() {
        assertThat(db.queryForObject("""
                SELECT count(*) FROM pg_indexes WHERE tablename='sealed_gifts'
                  AND indexname='sealed_pending_reveal' AND indexdef LIKE '%reveal_at, id%'
                  AND indexdef LIKE '%canceled_at IS NULL%' AND indexdef LIKE '%reveal_event_recorded_at IS NULL%'
                """, Integer.class)).isOne();
    }

    @Test
    void overlappingWorkersSkipLockedAndDrainBacklogAfterRestart() {
        long a = overdue("a");
        long b = overdue("b");
        long c = overdue("c");
        var second = worker();
        assertThat(second).isNotSameAs(first);
        tx.executeWithoutResult(status -> {
            first.run();
            // First transaction still holds the first row while the other instance commits.
            CompletableFuture.runAsync(second::run).orTimeout(10, TimeUnit.SECONDS).join();
            assertThat(count()).isEqualTo(2);
        });
        worker().run();
        worker().run();
        assertThat(db.queryForList("SELECT aggregate_id FROM outbox WHERE event_type='SealedGiftRevealed' AND topic='sealed-events'",
                String.class)).containsExactlyInAnyOrder(""+a, ""+b, ""+c);
        assertThat(db.queryForList("SELECT payload::text FROM outbox", String.class))
                .allSatisfy(json -> assertThat(json).contains("recipientId","giftId","revealAt").doesNotContain("private-", "title", "content"));
        assertThat(marked()).isEqualTo(3);
    }

    @Test
    void cancellationInProgressAtDeadlineWins() {
        long id = overdue("cancel");
        db.update("UPDATE sealed_gifts SET reveal_at = clock_timestamp() + interval '1 second'");
        tx.executeWithoutResult(status -> {
            assertThat(db.update("UPDATE sealed_gifts SET canceled_at=clock_timestamp() WHERE id=? AND reveal_at>clock_timestamp()", id)).isOne();
            db.execute("SELECT pg_sleep(1.1)");
            CompletableFuture.runAsync(worker()::run).orTimeout(5, TimeUnit.SECONDS).join();
        });
        worker().run();
        assertThat(count()).isZero();
        assertThat(marked()).isZero();
    }

    @Test
    void rollbackRestoresEligibility() {
        overdue("retry");
        tx.executeWithoutResult(status -> {
            worker().run();
            assertThat(count()).isOne();
            assertThat(marked()).isOne();
            status.setRollbackOnly();
        });
        assertThat(marked()).isZero();
        assertThat(count()).isZero();
        worker().run();
        assertThat(count()).isOne();
    }

    int count() {
        return db.queryForObject("SELECT count(*) FROM outbox", Integer.class);
    }

    int marked() {
        return db.queryForObject("SELECT count(*) FROM sealed_gifts WHERE reveal_event_recorded_at IS NOT NULL", Integer.class);
    }

    @Test
    void unpaidGiftCannotBlockOrJoinLegacyReveals() {
        long unpaid = overdue("unpaid");
        db.update("UPDATE sealed_gifts SET payment_pending=true WHERE id=?", unpaid);
        long legacy = overdue("legacy");
        first.run();
        first.run();
        assertThat(db.queryForList("SELECT aggregate_id FROM outbox", String.class))
                .containsExactly(Long.toString(legacy));
        assertThat(db.queryForObject("SELECT reveal_event_recorded_at IS NULL FROM sealed_gifts WHERE id=?",
                Boolean.class, unpaid)).isTrue();
    }
}
