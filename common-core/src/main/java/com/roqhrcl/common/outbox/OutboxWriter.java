package com.roqhrcl.common.outbox;

import com.roqhrcl.common.event.EventEnvelope;
import com.roqhrcl.common.observability.RequestTrace;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

public class OutboxWriter {

    private final EntityManager entityManager;
    private final JsonMapper jsonMapper;
    public OutboxWriter(EntityManager entityManager, JsonMapper jsonMapper) {
        this.entityManager = entityManager;
        this.jsonMapper = jsonMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(String topic, EventEnvelope<?> envelope) {
        write(topic, envelope, 1);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(String topic, EventEnvelope<?> envelope, long sequence) {
        String payload = jsonMapper.writeValueAsString(envelope);
        OutboxEvent event = new OutboxEvent(
                envelope.eventId(),
                envelope.key(),
                envelope.eventType(),
                topic,
                payload,
                envelope.occurredAt(), sequence, RequestTrace.current());
        entityManager.persist(event);
    }
}
