package pl.betstream.bet.domain;

import java.util.UUID;

/** No odds are known for the match. */
public class OddsNotFoundException extends RuntimeException {

    private final UUID matchId;

    public OddsNotFoundException(UUID matchId) {
        super("no odds for match " + matchId);
        this.matchId = matchId;
    }

    public UUID matchId() {
        return matchId;
    }
}
