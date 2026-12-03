package pl.betstream.wallet.application.port.out;

/** Delivery state of an outbox record, as seen by readers outside the persistence adapter. */
public enum OutboxState {
    /** Stored, not yet confirmed by Kafka. */
    PENDING,
    /** Acknowledged by Kafka. */
    SENT
}
