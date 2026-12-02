package pl.betstream.bet.application;

/**
 * A dependency needed to place bets safely (Redis: rate limit, idempotency, odds) cannot be
 * reached, so the request is refused rather than processed without those guarantees.
 */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
