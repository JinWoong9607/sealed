package com.roqhrcl.notification;

import com.roqhrcl.common.event.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class NotificationConsumerTest {
    static final String TOPIC = "sealed-events";
    static final String GROUP = "sealed-notification-v1";
    @Autowired JdbcTemplate db;
    @Autowired JsonMapper json;
    @Autowired KafkaListenerEndpointRegistry listeners;
    @MockitoSpyBean KafkaTemplate<?, ?> template;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired ConsumerFactory<String, String> consumers;

    @BeforeEach
    void requireConsumer() {
        assertThat(listeners.getListenerContainers()).as("reveal consumer").isNotEmpty();
    }

    String event(long gift) {
        return json.writeValueAsString(new SealedGiftRevealed(gift, 7, Instant.now()).envelope());
    }

    long send(long id, String body) throws Exception {
        return kafka.send(TOPIC, 0, Long.toString(id), body).get(10, TimeUnit.SECONDS)
                .getRecordMetadata().offset();
    }

    int count(long gift) {
        return db.queryForObject("SELECT count(*) FROM notifications WHERE gift_id=?", Integer.class, gift);
    }

    void delivered(long id) {
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(count(id)).isOne());
    }

    @Test
    void duplicateAndRegeneratedIdsProduceOneNotification() throws Exception {
        String message = event(11);
        send(11, message);
        send(11, message);
        send(11, event(11));
        send(11, json.writeValueAsString(EventEnvelope.of("SealedGiftCanceled", 1, "11", Map.of("giftId",11))));
        send(12, event(12));
        delivered(12);
        assertThat(count(11)).isOne();
        assertThat(db.queryForObject("SELECT count(*) FROM processed_event WHERE consumer=?", Integer.class, GROUP))
                .isGreaterThanOrEqualTo(3);
    }

    @Test
    void transientDatabaseFailureRollsBackDedupAndRetries() throws Exception {
        // PostgreSQL sequence increments survive rollback, so only the first insert fails.
        db.execute("CREATE SEQUENCE transient_attempt");
        db.execute("""
                CREATE FUNCTION fail_once() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.gift_id=21 AND nextval('transient_attempt')=1 THEN
                    RAISE EXCEPTION 'temporary' USING ERRCODE='40001';
                  END IF;
                  RETURN NEW;
                END $$
                """);
        db.execute("CREATE TRIGGER fail_once BEFORE INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION fail_once()");
        send(21, event(21));
        delivered(21);
        assertThat(db.queryForObject("SELECT last_value FROM transient_attempt", Long.class)).isEqualTo(2);
    }

    @Test
    void invalidJsonVersionAndPersistentDbFailureGoToDltThenContinue() throws Exception {
        db.execute("ALTER TABLE notifications ADD CONSTRAINT persistent_failure CHECK (gift_id <> 32)");
        String unsupported = json.writeValueAsString(EventEnvelope.of(SealedGiftRevealed.TYPE, 2, "31",
                new SealedGiftRevealed(31, 7, Instant.now())));
        String failed = event(32);
        send(30, "{malformed");
        send(31, unsupported);
        send(32, failed);
        send(33, event(33));
        delivered(33);
        assertThat(count(31) + count(32)).isZero();
        try (var reader = consumers.createConsumer("test-dlt", null, null)) {
            reader.subscribe(List.of("sealed-events-dlt"));
            var values = new ArrayList<String>();
            await().pollInSameThread().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                reader.poll(Duration.ofMillis(300)).forEach(r -> values.add(r.value()));
                assertThat(values).contains("{malformed", unsupported, failed);
            });
        }
    }

    @Test
    void failedDltSendDoesNotAdvanceOffset() throws Exception {
        AtomicBoolean block = new AtomicBoolean(true);
        AtomicInteger failures = new AtomicInteger();
        doAnswer(invocation -> {
            ProducerRecord<?,?> record = invocation.getArgument(0);
            if (record.topic().equals("sealed-events-dlt") && block.get()) {
                failures.incrementAndGet();
                return CompletableFuture.failedFuture(new IllegalStateException("DLT unavailable"));
            }
            return invocation.callRealMethod();
        }).when(kafka).send(org.mockito.ArgumentMatchers.<ProducerRecord<String,String>>any());
        long badOffset = send(40, "{bad-dlt");
        send(41, event(41));
        try (var reader = consumers.createConsumer(GROUP, null, null)) {
            await().atMost(Duration.ofSeconds(20)).until(() -> failures.get() >= 2);
            var partition = new TopicPartition(TOPIC, 0);
            var offset = reader.committed(Set.of(partition)).get(partition);
            assertThat(offset == null || offset.offset() <= badOffset).isTrue();
            assertThat(count(41)).isZero();
        } finally {
            block.set(false);
        }
        delivered(41);
    }

    @Test
    void manualReplayPreservesSingleReadNotification() throws Exception {
        String reveal = event(91);
        send(91, reveal);
        delivered(91);
        db.update("UPDATE notifications SET read_at=clock_timestamp() WHERE gift_id=91");
        // Scheduled was quarantined. Manual replay must not undo the read or duplicate delivery.
        send(91, json.writeValueAsString(EventEnvelope.of("SealedGiftScheduled", 1, "91", Map.of("giftId",91))));
        send(91, reveal);
        send(91, event(91));
        send(92, event(92));
        delivered(92);
        assertThat(count(91)).isOne();
        assertThat(db.queryForObject("SELECT read_at IS NOT NULL FROM notifications WHERE gift_id=91", Boolean.class)).isTrue();
    }

    @Test
    void listingAndUnreadIndexesAreMigrated() {
        assertThat(db.queryForList("SELECT indexname FROM pg_indexes WHERE tablename='notifications'", String.class))
                .contains("notifications_recipient_id_desc", "notifications_unread_recipient");
    }
}
