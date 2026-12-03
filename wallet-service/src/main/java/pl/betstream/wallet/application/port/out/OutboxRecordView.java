package pl.betstream.wallet.application.port.out;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Read-only view of one outbox record, for inspection.
 *
 * @param id          the event's {@code eventId}
 * @param aggregateId the bet the event is about (wallet events are keyed by bet)
 * @param payload     the event JSON exactly as stored (and published)
 * @param sentAt      when Kafka acknowledged it; {@code null} while {@link OutboxState#PENDING}
 */
public record OutboxRecordView(UUID id, UUID aggregateId, String topic, String messageKey, OutboxState status,
        Instant createdAt, Instant sentAt, String payload) {

    public OutboxRecordView {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(aggregateId, "aggregateId must not be null");
        Objects.requireNonNull(topic, "topic must not be null");
        Objects.requireNonNull(messageKey, "messageKey must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
    }
}
