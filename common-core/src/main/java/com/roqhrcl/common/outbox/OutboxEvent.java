package com.roqhrcl.common.outbox;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox")
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private UUID eventId;

    @Column(nullable = false, length = 64)
    private String aggregateId;
    @Column(nullable = false, length = 100)
    private String eventType;

    @Column(nullable = false, length = 100)
    private String topic;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String payload;

    @Column(nullable = false)
    private Instant occurredAt;
    @Column(length = 20)
    @Enumerated(EnumType.STRING)
    private OutboxStatus status = OutboxStatus.PENDING;
    private Instant nextAttemptAt;
    private long aggregateSequence;

    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    private String lastError;
    private Instant lastFailedAt;

    @Column(length = 64)
    private String traceId;

    protected OutboxEvent() {}

    public OutboxEvent(UUID eventId, String aggregateId, String eventType,
                       String topic, String payload, Instant occurredAt, long sequence) {
        this(eventId, aggregateId, eventType, topic, payload, occurredAt, sequence, null);
    }

    public OutboxEvent(UUID eventId, String aggregateId, String eventType,
                       String topic, String payload, Instant occurredAt, long sequence, String traceId) {
        this.eventId = eventId;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.topic = topic;
        this.payload = payload;
        this.occurredAt = occurredAt;
        this.nextAttemptAt = occurredAt;
        this.aggregateSequence = sequence;
        this.traceId = traceId;
    }

    public Long getId() { return id; }
    public UUID getEventId() { return eventId; }
    public String getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public String getTopic() { return topic; }
    public String getPayload() { return payload; }
    public Instant getOccurredAt() { return occurredAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }
    public String getTraceId() { return traceId; }

}
