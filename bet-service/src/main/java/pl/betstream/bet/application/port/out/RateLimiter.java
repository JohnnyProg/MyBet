package pl.betstream.bet.application.port.out;

import java.util.UUID;

/** Per-user limit of bet placement requests, shared by all instances. */
public interface RateLimiter {

    /**
     * Counts one request of the user.
     *
     * @return {@code true} if the request is within the limit, {@code false} if it must be refused
     * @throws pl.betstream.bet.application.ServiceUnavailableException if the limit cannot be checked
     */
    boolean tryAcquire(UUID userId);
}
