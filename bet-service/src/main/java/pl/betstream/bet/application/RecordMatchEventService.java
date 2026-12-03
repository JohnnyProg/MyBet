package pl.betstream.bet.application;

import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.RecordMatchEvent;
import java.util.UUID;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.application.port.out.ProcessedEvents;
import pl.betstream.bet.application.port.out.Transactions;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchSnapshot;

/**
 * Applies match lifecycle events to the catalog, in one transaction with the event's
 * {@code processed_events} record (Stage 6). All events of a match arrive on one Kafka partition and
 * are handled by one thread, so read-then-write needs no locking.
 */
public class RecordMatchEventService implements RecordMatchEvent {

    private static final Logger log = LoggerFactory.getLogger(RecordMatchEventService.class);

    private final MatchRepository matches;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;

    public RecordMatchEventService(MatchRepository matches, ProcessedEvents processedEvents,
            Transactions transactions) {
        this.matches = Objects.requireNonNull(matches, "matches must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    @Override
    public boolean record(UUID eventId, MatchSnapshot snapshot) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        return transactions.inTransaction(() -> {
            if (!processedEvents.markProcessed(eventId)) {
                log.debug("Ignored match event {}: already processed", eventId);
                return false;
            }
            return apply(snapshot);
        });
    }

    private boolean apply(MatchSnapshot snapshot) {
        Optional<Match> stored = matches.findById(snapshot.matchId());
        if (stored.isEmpty()) {
            matches.save(Match.from(snapshot));
            return true;
        }
        Match match = stored.get();
        if (!match.apply(snapshot)) {
            log.debug("Ignored {} event for match {}: already {}", snapshot.status(), snapshot.matchId(),
                    match.status());
            return false;
        }
        matches.save(match);
        return true;
    }
}
