package pl.betstream.bet.domain;

import java.util.UUID;

/** The match no longer accepts bets because it is finished. */
public class MatchClosedException extends RuntimeException {

    private final UUID matchId;

    public MatchClosedException(UUID matchId) {
        super("match " + matchId + " is finished and accepts no bets");
        this.matchId = matchId;
    }

    public UUID matchId() {
        return matchId;
    }
}
