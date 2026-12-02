package pl.betstream.bet.application;

import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.RecordMatchEvent;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchSnapshot;

/**
 * Applies match lifecycle events to the catalog. All events of a match arrive on one Kafka
 * partition and are handled by one thread, so read-then-write needs no locking.
 */
public class RecordMatchEventService implements RecordMatchEvent {

    private static final Logger log = LoggerFactory.getLogger(RecordMatchEventService.class);

    private final MatchRepository matches;

    public RecordMatchEventService(MatchRepository matches) {
        this.matches = Objects.requireNonNull(matches, "matches must not be null");
    }

    @Override
    public boolean record(MatchSnapshot snapshot) {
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
