package pl.betstream.bet.domain;

import java.util.Optional;
import java.util.UUID;

/**
 * The odds the client expected are not the current odds of the selection, or the match has no
 * odds yet. Carries the current odds, if any, so the client can retry at them.
 */
public class OddsChangedException extends RuntimeException {

    private final UUID matchId;
    private final transient Odds currentOdds;

    public OddsChangedException(UUID matchId, Optional<Odds> currentOdds) {
        super(currentOdds.isPresent()
                ? "odds of match " + matchId + " changed (now version " + currentOdds.get().version() + ")"
                : "no odds for match " + matchId);
        this.matchId = matchId;
        this.currentOdds = currentOdds.orElse(null);
    }

    public UUID matchId() {
        return matchId;
    }

    /** The current odds, or empty if the match has none. */
    public Optional<Odds> currentOdds() {
        return Optional.ofNullable(currentOdds);
    }
}
