package pl.betstream.settlement.adapters.outbound.persistence;

/** Delivery state of an outbox record. */
public enum OutboxStatus {
    /** Not yet confirmed by Kafka. */
    PENDING,
    /** Acknowledged by Kafka; {@code sent_at} is set. */
    SENT
}
