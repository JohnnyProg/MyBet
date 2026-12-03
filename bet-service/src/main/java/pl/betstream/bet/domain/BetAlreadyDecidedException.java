package pl.betstream.bet.domain;

import java.util.UUID;

/** A decided bet was asked to change to the opposite decision; decisions are final. */
public class BetAlreadyDecidedException extends RuntimeException {

    private final UUID betId;
    private final BetStatus current;
    private final BetStatus requested;

    public BetAlreadyDecidedException(UUID betId, BetStatus current, BetStatus requested) {
        super("bet " + betId + " is already " + current + " and cannot become " + requested);
        this.betId = betId;
        this.current = current;
        this.requested = requested;
    }

    public UUID betId() {
        return betId;
    }

    public BetStatus current() {
        return current;
    }

    public BetStatus requested() {
        return requested;
    }
}
