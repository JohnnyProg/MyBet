package pl.betstream.bet.application;

/**
 * A dependency cannot be reached: Redis for placing bets safely (rate limit, idempotency, odds),
 * so the request is refused rather than processed without those guarantees, or Redis for the
 * leaderboard.
 */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
