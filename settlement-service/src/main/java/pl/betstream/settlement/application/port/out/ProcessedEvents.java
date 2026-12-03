package pl.betstream.settlement.application.port.out;

import java.util.UUID;

/**
 * Consumed events already applied, by {@code eventId} (table {@code processed_events}). Called inside the
 * transaction of the change the event causes, so the record and the change commit together or not at all.
 */
public interface ProcessedEvents {

    /**
     * Records the event as processed. Must run inside a transaction. A concurrent call for the same id
     * waits until the other transaction ends.
     *
     * @return {@code true} if it was recorded now, {@code false} if it was processed before (a duplicate)
     */
    boolean markProcessed(UUID eventId);
}
