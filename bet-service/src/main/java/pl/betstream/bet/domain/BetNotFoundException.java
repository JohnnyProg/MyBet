package pl.betstream.bet.domain;

import java.util.UUID;

/** No bet has the given id. */
public class BetNotFoundException extends RuntimeException {

    private final UUID betId;

    public BetNotFoundException(UUID betId) {
        super("bet " + betId + " not found");
        this.betId = betId;
    }

    public UUID betId() {
        return betId;
    }
}
