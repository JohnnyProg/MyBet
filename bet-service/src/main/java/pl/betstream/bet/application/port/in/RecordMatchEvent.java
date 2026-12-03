package pl.betstream.bet.application.port.in;

import java.util.UUID;
import pl.betstream.bet.domain.MatchSnapshot;

/** Records a match lifecycle event in the catalog. */
public interface RecordMatchEvent {

    /**
     * Creates the match if unknown, otherwise moves it forward, in one transaction that records the
     * event in {@code processed_events}; already processed events, stale and duplicate snapshots are
     * ignored.
     *
     * @return {@code true} if the stored match was created or changed
     */
    boolean record(UUID eventId, MatchSnapshot snapshot);
}
