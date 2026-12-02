package pl.betstream.bet.application.port.out;

import java.util.UUID;

/** A bet with this id is already stored. */
public class BetAlreadyExistsException extends RuntimeException {

    private final UUID betId;

    public BetAlreadyExistsException(UUID betId, Throwable cause) {
        super("bet " + betId + " already exists", cause);
        this.betId = betId;
    }

    public UUID betId() {
        return betId;
    }
}
