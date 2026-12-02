package pl.betstream.bet.application;

import java.util.Objects;
import java.util.UUID;
import pl.betstream.bet.application.port.in.GetOdds;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.domain.Odds;
import pl.betstream.bet.domain.OddsNotFoundException;

/**
 * Serves odds from the cache only. Depending on nothing but {@link OddsCache} makes the "no
 * database on the odds read path" rule structural (checked by ArchitectureTest).
 */
public class GetOddsService implements GetOdds {

    private final OddsCache cache;

    public GetOddsService(OddsCache cache) {
        this.cache = Objects.requireNonNull(cache, "cache must not be null");
    }

    @Override
    public Odds get(UUID matchId) {
        return cache.find(matchId).orElseThrow(() -> new OddsNotFoundException(matchId));
    }
}
