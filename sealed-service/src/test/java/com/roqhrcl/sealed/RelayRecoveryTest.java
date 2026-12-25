package com.roqhrcl.sealed;

import com.roqhrcl.common.event.SealedGiftRevealed;
import com.roqhrcl.common.outbox.OutboxRelay;
import com.roqhrcl.common.outbox.RelaySettings;
import com.roqhrcl.common.outbox.OutboxWriter;

import java.time.Instant;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.*;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"outbox.relay.enabled=false", "reveal.enabled=false"})
@Import(TestcontainersConfiguration.class)
class RelayRecoveryTest {
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired OutboxWriter writer;

    @Autowired KafkaTemplate<String, String> kafka;

    private RelaySettings settings(int batch) {
        return new RelaySettings(batch, 30000, 1000, 60000, 2, 4, 5000);
    }

    @BeforeEach
    void reset() {
        db.update("DELETE FROM outbox");
    }

    void write(long id, String topic) {
        tx.executeWithoutResult(status ->
                writer.write(topic, new SealedGiftRevealed(id, 8, Instant.now()).envelope()));
    }

    @Test
    void poisonDoesNotBlockHealthyRecords() {
        write(1, "invalid topic");
        write(2, "sealed-events");
        new OutboxRelay(db, kafka, tx, settings(2), java.util.concurrent.ForkJoinPool.commonPool()).relay();
        assertThat(db.queryForList("SELECT aggregate_id FROM outbox WHERE published_at IS NOT NULL", String.class))
                .containsExactly("2");
    }

    @Test
    void failedHeadYieldsNextBatchAndReportsBacklog() {
        write(1, "invalid topic");
        write(2, "sealed-events");
        var relay = new OutboxRelay(db, kafka, tx, settings(1), java.util.concurrent.ForkJoinPool.commonPool());
        relay.relay();
        relay.relay();
        assertThat(db.queryForObject("SELECT count(*) FROM outbox WHERE published_at IS NOT NULL", Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT failed FROM outbox_backlog", Integer.class)).isOne();
    }

    @Test
    void unreachableBrokerPreservesRowAndRecoveryResends() {
        write(3, "sealed-events");
        var factory = kafka.getProducerFactory().copyWithConfigurationOverride(
                Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "127.0.0.1:1"));
        try {
            new OutboxRelay(db, new KafkaTemplate<>(factory), tx, settings(1), java.util.concurrent.ForkJoinPool.commonPool()).relay();
        } finally {
            factory.reset();
        }
        assertThat(db.queryForObject("SELECT attempts FROM outbox WHERE published_at IS NULL", Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT next_attempt_at>last_failed_at FROM outbox",Boolean.class)).isTrue();
        db.update("UPDATE outbox SET next_attempt_at=now()");
        new OutboxRelay(db, kafka, tx, settings(1), java.util.concurrent.ForkJoinPool.commonPool()).relay();
        assertThat(db.queryForObject("SELECT attempts FROM outbox WHERE published_at IS NOT NULL", Integer.class)).isEqualTo(2);
    }

    @Test
    void brokerAckBeforeRollbackProducesTwoCopiesWithSameEventId() {
        write(4, "sealed-events");
        var relay = new OutboxRelay(db, kafka, tx, settings(1), java.util.concurrent.ForkJoinPool.commonPool());
        String id = db.queryForObject("SELECT event_id::text FROM outbox", String.class);
        // Independent result transaction must fail after the broker ACK.
        db.execute("ALTER TABLE outbox ADD CONSTRAINT reject_ack CHECK (published_at IS NULL)");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(relay::relay)
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        } finally {
            db.execute("ALTER TABLE outbox DROP CONSTRAINT reject_ack");
        }
        assertThat(db.queryForObject("SELECT status FROM outbox",String.class)).isEqualTo("CLAIMED");
        db.update("UPDATE outbox SET claimed_at=now()-interval '2 hours', lease_until=now()-interval '1 hour'");
        relay.relay();
        try (var consumer = consumers.createConsumer("ack-test", null, null)) {
            consumer.subscribe(java.util.List.of("sealed-events"));
            var seen = new java.util.ArrayList<String>();
            org.awaitility.Awaitility.await().pollInSameThread().atMost(java.time.Duration.ofSeconds(20))
                    .untilAsserted(() -> {
                        for (var record : consumer.poll(java.time.Duration.ofMillis(300))) {
                            if (record.value().contains(id)) seen.add(record.key());
                        }
                        assertThat(seen).containsExactly("4", "4");
                    });
        }
    }

    @Autowired ConsumerFactory<String, String> consumers;

    @Test
    void quarantineReleasesSuccessorAndManualReplay() {
        write(10, "sealed-events");
        db.update("UPDATE outbox SET status='QUARANTINED', quarantined_at=now()");
        tx.executeWithoutResult(s -> writer.write("sealed-events",
                new SealedGiftRevealed(10, 8, Instant.now()).envelope(), 2));
        var relay = new OutboxRelay(db, kafka, tx, settings(2), java.util.concurrent.ForkJoinPool.commonPool());
        relay.relay();
        assertThat(db.queryForList("SELECT status FROM outbox ORDER BY id",String.class))
                .containsExactly("QUARANTINED","PUBLISHED");
        assertThat(db.queryForObject("SELECT quarantined FROM outbox_backlog",Integer.class)).isOne();
        db.update("UPDATE outbox SET status='PENDING', quarantined_at=null WHERE status='QUARANTINED'");
        relay.relay();
        assertThat(db.queryForObject("SELECT count(*) FROM outbox WHERE status='PUBLISHED'",Integer.class)).isEqualTo(2);
    }

    @Test
    void futureHeadBlocksOnlySameGiftAndExpiredLeaseRecovers() {
        write(12, "sealed-events");
        db.update("UPDATE outbox SET next_attempt_at=now()+interval '1 hour'");
        tx.executeWithoutResult(s -> writer.write("sealed-events",
                new SealedGiftRevealed(12, 8, Instant.now()).envelope(), 2));
        write(13, "sealed-events");
        var relay = new OutboxRelay(db,kafka,tx, settings(4), java.util.concurrent.ForkJoinPool.commonPool());
        relay.relay();
        assertThat(db.queryForList("SELECT aggregate_id FROM outbox WHERE published_at IS NOT NULL",String.class))
                .containsExactly("13");
        db.update("""
            UPDATE outbox SET status='CLAIMED', claim_token=gen_random_uuid(),
              claimed_at=now()-interval '2 hours',lease_until=now()-interval '1 hour',
              next_attempt_at=now() WHERE aggregate_id='12' AND aggregate_sequence=1
            """);
        relay.relay();
        relay.relay();
        assertThat(db.queryForObject("SELECT count(*) FROM outbox WHERE status='PUBLISHED'",Integer.class)).isEqualTo(3);
    }

    @Test
    void permanentErrorIsNotRetried() {
        write(14, "invalid topic");
        var relay = new OutboxRelay(db,kafka,tx, settings(2), java.util.concurrent.ForkJoinPool.commonPool());
        relay.relay();
        relay.relay();
        assertThat(db.queryForObject("SELECT status || attempts FROM outbox",String.class)).isEqualTo("QUARANTINED1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimCommittedBeforeSendAndStaleAckIgnored() {
        write(15, "sealed-events");
        KafkaTemplate<String,String> producer = org.mockito.Mockito.mock(KafkaTemplate.class);
        org.mockito.Mockito.when(producer.send(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString()))
            .thenAnswer(call -> {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                        .isActualTransactionActive()).isFalse();
                assertThat(db.update("UPDATE outbox SET claim_token=gen_random_uuid() WHERE status='CLAIMED'")).isOne();
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            });
        new OutboxRelay(db, producer,tx, settings(1), java.util.concurrent.ForkJoinPool.commonPool()).relay();
        assertThat(db.queryForObject("SELECT status FROM outbox",String.class)).isEqualTo("CLAIMED");
    }

    @Test
    void drainWithoutWaitingForAnotherTick() {
        for (int i=21; i<=23; i++) write(i,"sealed-events");
        new OutboxRelay(db,kafka,tx,settings(1), java.util.concurrent.ForkJoinPool.commonPool()).relay();
        assertThat(db.queryForObject("SELECT count(*) FROM outbox WHERE status='PUBLISHED'",Integer.class)).isEqualTo(3);
    }

    @Test
    @SuppressWarnings("unchecked")
    void independentGiftsOverlapButSuccessorWaits() throws Exception {
        write(31,"sealed-events");
        write(32,"sealed-events");
        tx.executeWithoutResult(s -> writer.write("sealed-events",
                new SealedGiftRevealed(31,8,Instant.now()).envelope(), 2));
        KafkaTemplate<String,String> producer = org.mockito.Mockito.mock(KafkaTemplate.class);
        var pending = new java.util.concurrent.CompletableFuture<org.springframework.kafka.support.SendResult<String,String>>();
        var calls = new java.util.concurrent.CopyOnWriteArrayList<String>();
        org.mockito.Mockito.when(producer.send(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString()))
            .thenAnswer(call -> {
                String key = call.getArgument(1);
                calls.add(key);
                return pending;
            });
        var relay = new OutboxRelay(db,producer,tx,settings(2), java.util.concurrent.ForkJoinPool.commonPool());
        var running = java.util.concurrent.CompletableFuture.runAsync(relay::relay);
        try {
            org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(4))
                    .untilAsserted(() -> assertThat(calls).containsExactlyInAnyOrder("31","32"));
            new OutboxRelay(db,producer,tx,settings(2), java.util.concurrent.ForkJoinPool.commonPool()).relay();
            assertThat(calls).hasSize(2);
        } finally {
            pending.complete(null);
            running.get(10,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertThat(calls).hasSize(3);
        assertThat(calls.get(2)).isEqualTo("31");
    }
}
