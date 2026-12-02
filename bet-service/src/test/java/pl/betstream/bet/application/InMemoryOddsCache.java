package pl.betstream.bet.application;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.domain.Odds;

/** Same rule as the Redis Lua script, via {@link Odds#supersedes}. */
class InMemoryOddsCache implements OddsCache {

    private final Map<UUID, Odds> odds = new HashMap<>();

    @Override
    public synchronized boolean saveIfNewer(Odds update) {
        Odds cached = odds.get(update.matchId());
        if (!update.supersedes(cached == null ? null : cached.version())) {
            return false;
        }
        odds.put(update.matchId(), update);
        return true;
    }

    @Override
    public synchronized Optional<Odds> find(UUID matchId) {
        return Optional.ofNullable(odds.get(matchId));
    }
}
