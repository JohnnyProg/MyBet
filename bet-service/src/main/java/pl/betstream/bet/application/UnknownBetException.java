package pl.betstream.bet.application;

import java.util.UUID;

/** A wallet outcome names a bet bet-service does not know; the message is logged and skipped. */
public class UnknownBetException extends RuntimeException {

    private final UUID betId;

    public UnknownBetException(UUID betId) {
        super("wallet outcome for unknown bet " + betId);
        this.betId = betId;
    }

    public UUID betId() {
        return betId;
    }
}
