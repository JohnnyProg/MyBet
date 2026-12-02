package pl.betstream.bet.application;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import pl.betstream.bet.application.port.out.RateLimiter;

/** Allows {@code limit} requests per user in total (one never-ending window). */
class InMemoryRateLimiter implements RateLimiter {

    private final Map<UUID, Integer> counts = new HashMap<>();
    int limit = Integer.MAX_VALUE;
    RuntimeException failure;

    @Override
    public synchronized boolean tryAcquire(UUID userId) {
        if (failure != null) {
            throw failure;
        }
        return counts.merge(userId, 1, Integer::sum) <= limit;
    }
}
