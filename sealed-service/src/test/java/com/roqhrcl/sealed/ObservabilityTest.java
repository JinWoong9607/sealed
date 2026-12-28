package com.roqhrcl.sealed;

import com.roqhrcl.common.event.EventEnvelope;
import com.roqhrcl.common.outbox.OutboxRelay;
import com.roqhrcl.common.outbox.OutboxWriter;
import com.roqhrcl.common.outbox.RelaySettings;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ForkJoinPool;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"outbox.relay.enabled=false", "reveal.enabled=false"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ObservabilityTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired TransactionTemplate tx;
    @Autowired OutboxWriter outboxWriter;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired ConsumerFactory<String, String> consumerFactory;

    @BeforeEach
    void reset() {
        db.update("DELETE FROM outbox");
        db.update("DELETE FROM sealed_gifts");
    }

    @Test
    void exposesActuatorHealthAndPrometheusWithoutAuthWhileProtectingApi() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());

        String metrics = mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(metrics).contains("hikaricp_connections_active");

        mvc.perform(get("/api/sealeds/sent")).andExpect(status().isUnauthorized());
    }

    @Test
    void propagatesRequestIdThroughHttpOutboxAndKafkaHeader() throws Exception {
        mvc.perform(post("/api/sealeds")
                        .with(jwt().jwt(j -> j.subject("7")))
                        .header("Idempotency-Key", "obs-gift-1")
                        .header("X-Request-Id", "trace-e2e-777")
                        .contentType("application/json")
                        .content("""
                                {"recipientId":8,"title":"obs","content":"secret-body-999","revealAt":"2099-01-01T00:00:00Z"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Request-Id", "trace-e2e-777"));

        assertThat(MDC.get("traceId")).isNull();

        String traceTopic = "outbox-trace-test";
        EventEnvelope<Map<String, String>> envelope = EventEnvelope.of(
                "SealedTraceCheck", 1, "trace-key-1", Map.of("giftId", "99"));
        MDC.put("traceId", "trace-outbox-888");
        try {
            tx.executeWithoutResult(status -> outboxWriter.write(traceTopic, envelope));
        } finally {
            MDC.remove("traceId");
        }

        assertThat(db.queryForObject(
                "SELECT trace_id FROM outbox WHERE event_id = ?", String.class, envelope.eventId()))
                .isEqualTo("trace-outbox-888");

        var settings = new RelaySettings(10, 30000, 1000, 60000, 2, 4, 5000);
        new OutboxRelay(db, kafka, tx, settings, ForkJoinPool.commonPool()).relay();

        Properties overrides = new Properties();
        overrides.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (Consumer<String, String> consumer = consumerFactory.createConsumer("obs-relay-test", null, null, overrides)) {
            consumer.subscribe(List.of(traceTopic));
            ConsumerRecord<String, String> record = KafkaTestUtils.getSingleRecord(consumer, traceTopic, Duration.ofSeconds(10));
            var header = record.headers().lastHeader("X-Request-Id");
            assertThat(header).isNotNull();
            assertThat(new String(header.value(), StandardCharsets.UTF_8)).isEqualTo("trace-outbox-888");
        }
    }
}
