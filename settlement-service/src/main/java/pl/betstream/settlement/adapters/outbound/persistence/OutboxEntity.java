package pl.betstream.settlement.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/**
 * Row of {@code outbox} (migration V1): one event to publish, with its topic, key and payload
 * exactly as they go to Kafka. The id is the event's {@code eventId}.
 *
 * <p>{@link Persistable} with {@code isNew() == true} until stored, so Spring Data's {@code save}
 * inserts with {@code persist} instead of {@code merge}-ing an entity whose id is assigned.
 */
@Entity
@Table(name = "outbox")
public class OutboxEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Column(nullable = false, length = 100)
    private String topic;

    @Column(name = "message_key", nullable = false, length = 100)
    private String messageKey;

    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OutboxStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    /** W3C propagation headers as JSON, or {@code null} (Stage 7, migration V3). */
    @Column(name = "trace_context", length = 512)
    private String traceContext;

    @Transient
    private boolean isNew = true;

    protected OutboxEntity() {
        // for JPA
    }

    /**
     * A new {@link OutboxStatus#PENDING} record.
     *
     * @param traceContext the trace context of the writing transaction, or {@code null} if none
     */
    public static OutboxEntity pending(UUID id, UUID aggregateId, String topic, String messageKey, String payload,
            Instant createdAt, String traceContext) {
        OutboxEntity entity = new OutboxEntity();
        entity.id = Objects.requireNonNull(id, "id must not be null");
        entity.aggregateId = Objects.requireNonNull(aggregateId, "aggregateId must not be null");
        entity.topic = Objects.requireNonNull(topic, "topic must not be null");
        entity.messageKey = Objects.requireNonNull(messageKey, "messageKey must not be null");
        entity.payload = Objects.requireNonNull(payload, "payload must not be null");
        entity.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        entity.traceContext = traceContext;
        entity.status = OutboxStatus.PENDING;
        return entity;
    }

    /** Marks the record as acknowledged by Kafka. */
    public void markSent(Instant now) {
        this.status = OutboxStatus.SENT;
        this.sentAt = Objects.requireNonNull(now, "now must not be null");
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public UUID aggregateId() {
        return aggregateId;
    }

    public String topic() {
        return topic;
    }

    public String messageKey() {
        return messageKey;
    }

    public String payload() {
        return payload;
    }

    public OutboxStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant sentAt() {
        return sentAt;
    }

    /** The stored trace context, or {@code null}. */
    public String traceContext() {
        return traceContext;
    }
}
