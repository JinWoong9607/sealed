package com.roqhrcl.notification;

import com.roqhrcl.common.kafka.SealedTopics;

import com.roqhrcl.common.event.SealedGiftRevealed;
import com.roqhrcl.common.idempotency.ProcessedEventRecorder;
import com.roqhrcl.common.kafka.InvalidEventException;
import com.roqhrcl.common.observability.RequestTrace;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Component
public class NotificationConsumer {
    private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);
    static final String GROUP = "sealed-notification-v1";
    private final JdbcTemplate db;
    private final JsonMapper json;
    private final ProcessedEventRecorder processed;

    public NotificationConsumer(JdbcTemplate db, JsonMapper json, ProcessedEventRecorder processed) {
        this.db = db;
        this.json = json;
        this.processed = processed;
    }

    @Transactional
    @KafkaListener(topics = SealedTopics.SEALED_EVENTS, groupId = GROUP)
    public void receive(ConsumerRecord<String, String> record) {
        String traceId = extractTraceId(record);
        MDC.put(RequestTrace.MDC_KEY, traceId);
        try {
            if (record.value() == null) throw new InvalidEventException("Missing envelope");
            var root = json.readTree(record.value());
            String type = root.path("eventType").asString("");
            if ("SealedGiftScheduled".equals(type) || "SealedGiftCanceled".equals(type)) return;
            if (!SealedGiftRevealed.TYPE.equals(type) || !root.path("version").isIntegralNumber()
                    || root.path("version").asLong() != SealedGiftRevealed.VERSION) {
                throw new InvalidEventException("Unsupported event type or version");
            }
            store(record.key(), root);
        } finally {
            MDC.remove(RequestTrace.MDC_KEY);
        }
    }

    private static String extractTraceId(ConsumerRecord<String, String> record) {
        var header = record.headers().lastHeader(RequestTrace.HEADER);
        String raw = header != null && header.value() != null
                ? new String(header.value(), StandardCharsets.UTF_8)
                : null;
        return RequestTrace.normalizeOrGenerate(raw);
    }

    private void store(String key, tools.jackson.databind.JsonNode root) {
        UUID id;
        try {
            id = UUID.fromString(root.path("eventId").asString(""));
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("Invalid event id");
        }
        var gift = json.treeToValue(root.path("payload"), SealedGiftRevealed.class);
        if (gift == null || gift.giftId() <= 0 || gift.recipientId() <= 0 || gift.revealAt() == null
                || !Long.toString(gift.giftId()).equals(key)
                || !key.equals(root.path("key").asString(""))) {
            throw new InvalidEventException("Invalid gift or partition key");
        }
        if (!processed.markProcessed(GROUP, id)) return;
        db.update("""
                INSERT INTO notifications(recipient_id, gift_id, notification_type, source_event_id)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (recipient_id, gift_id, notification_type) DO NOTHING
                """, gift.recipientId(), gift.giftId(), SealedGiftRevealed.TYPE, id);
        log.info("NOTIFICATION_STORED giftId={} eventType={}", gift.giftId(), SealedGiftRevealed.TYPE);
    }
}
