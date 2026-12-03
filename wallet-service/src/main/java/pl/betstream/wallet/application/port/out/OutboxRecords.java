package pl.betstream.wallet.application.port.out;

import java.util.List;
import java.util.Optional;

/** Reads outbox records for inspection; never changes them and never interferes with the relay. */
public interface OutboxRecords {

    /** At most {@code limit} records, newest first (by creation time, then by id), optionally only those in {@code status}. */
    List<OutboxRecordView> findRecent(Optional<OutboxState> status, int limit);
}
