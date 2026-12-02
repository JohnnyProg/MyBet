package pl.betstream.bet.application;

import java.util.UUID;

/** The user sent more bet requests than the per-second limit allows. */
public class RateLimitedException extends RuntimeException {

    private final UUID userId;

    public RateLimitedException(UUID userId) {
        super("too many bet requests from user " + userId);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
