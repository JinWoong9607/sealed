package com.roqhrcl.sealed;

import com.roqhrcl.common.event.SealedGiftRevealed;
import com.roqhrcl.common.outbox.OutboxRelay;
import com.roqhrcl.common.outbox.OutboxWriter;
import jakarta.persistence.EntityManager;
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
    @Autowired EntityManager em;
    @Autowired KafkaTemplate<String, String> kafka;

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
        new OutboxRelay(em, kafka, tx, 2).relay();
        assertThat(db.queryForList("SELECT aggregate_id FROM outbox WHERE published_at IS NOT NULL", String.class))
                .containsExactly("2");
    }

    @Test
    void failedHeadYieldsNextBatchAndReportsBacklog() {
        write(1, "invalid topic");
        write(2, "sealed-events");
        var relay = new OutboxRelay(em, kafka, tx, 1);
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
            new OutboxRelay(em, new KafkaTemplate<>(factory), tx, 1).relay();
        } finally {
            factory.reset();
        }
        assertThat(db.queryForObject("SELECT attempts FROM outbox WHERE published_at IS NULL", Integer.class)).isOne();
        new OutboxRelay(em, kafka, tx, 1).relay();
        assertThat(db.queryForObject("SELECT attempts FROM outbox WHERE published_at IS NOT NULL", Integer.class)).isEqualTo(2);
    }

    @Test
    void brokerAckBeforeRollbackProducesTwoCopiesWithSameEventId() {
        write(4, "sealed-events");
        var relay = new OutboxRelay(em, kafka, tx, 1);
        String id = db.queryForObject("SELECT event_id::text FROM outbox", String.class);
        tx.executeWithoutResult(status -> {
            relay.relay();
            em.flush();
            assertThat(db.queryForObject("SELECT published_at IS NOT NULL FROM outbox", Boolean.class)).isTrue();
            status.setRollbackOnly();
        });
        assertThat(db.queryForObject("SELECT published_at IS NULL FROM outbox", Boolean.class)).isTrue();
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
}
