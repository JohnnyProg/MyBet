package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.wallet.application.port.out.OutboxRecordView;

@Schema(description = "One record of the transactional outbox")
public record OutboxRecordResponse(
        @Schema(description = "The event's eventId") UUID id,
        @Schema(description = "The bet the event is about") UUID aggregateId,
        @Schema(example = "wallet.funds-reserved") String topic,
        @Schema(description = "Kafka message key") String messageKey,
        @Schema(allowableValues = {"PENDING", "SENT"}) String status,
        Instant createdAt,
        @Schema(description = "When Kafka acknowledged the record; null while PENDING", nullable = true) Instant sentAt,
        @Schema(description = "The event JSON exactly as stored and published, as a string") String payload) {

    static OutboxRecordResponse from(OutboxRecordView view) {
        return new OutboxRecordResponse(view.id(), view.aggregateId(), view.topic(), view.messageKey(),
                view.status().name(), view.createdAt(), view.sentAt(), view.payload());
    }
}
