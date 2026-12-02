package pl.betstream.bet.domain;

import java.util.UUID;

/** The match is not in bet-service's catalog. */
public class MatchNotFoundException extends RuntimeException {

    private final UUID matchId;

    public MatchNotFoundException(UUID matchId) {
        super("match " + matchId + " not found");
        this.matchId = matchId;
    }

    public UUID matchId() {
        return matchId;
    }
}
