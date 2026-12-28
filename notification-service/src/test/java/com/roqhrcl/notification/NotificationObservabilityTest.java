package com.roqhrcl.notification;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.roqhrcl.common.event.SealedGiftRevealed;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class NotificationObservabilityTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired JsonMapper json;
    @Autowired KafkaTemplate<String, String> kafka;

    @Test
    void exposesActuatorHealthAndPrometheusWithoutAuthAndEchoesRequestId() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());

        String metrics = mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(metrics).contains("jvm_memory_used_bytes");

        mvc.perform(get("/api/notifications")).andExpect(status().isUnauthorized());

        mvc.perform(get("/api/notifications/unread-count")
                        .with(jwt().jwt(j -> j.subject("7")))
                        .header("X-Request-Id", "trace-noti-http-1"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "trace-noti-http-1"));
    }

    @Test
    void propagatesKafkaRequestIdHeaderIntoConsumerMdc() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(NotificationConsumer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            String payload = json.writeValueAsString(
                    new SealedGiftRevealed(777L, 7L, Instant.now()).envelope());
            var record = new ProducerRecord<>("sealed-events", "777", payload);
            record.headers().add("X-Request-Id", "trace-notify-999".getBytes(StandardCharsets.UTF_8));
            kafka.send(record).get(10, TimeUnit.SECONDS);

            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                Integer rows = db.queryForObject(
                        "SELECT count(*) FROM notifications WHERE gift_id = 777", Integer.class);
                assertThat(rows).isOne();
                assertThat(appender.list)
                        .anyMatch(e -> "trace-notify-999".equals(e.getMDCPropertyMap().get("traceId")));
            });
        } finally {
            logger.detachAppender(appender);
        }
    }
}
