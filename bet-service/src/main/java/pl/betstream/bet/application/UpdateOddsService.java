package pl.betstream.bet.application;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.UpdateOdds;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.domain.Odds;

/** Caches odds updates; stale and duplicate versions are ignored by the cache's compare-and-set. */
public class UpdateOddsService implements UpdateOdds {

    private static final Logger log = LoggerFactory.getLogger(UpdateOddsService.class);

    private final OddsCache cache;

    public UpdateOddsService(OddsCache cache) {
        this.cache = Objects.requireNonNull(cache, "cache must not be null");
    }

    @Override
    public boolean update(Odds odds) {
        boolean stored = cache.saveIfNewer(odds);
        if (!stored) {
            log.debug("Ignored odds v{} for match {}: cached version is equal or newer", odds.version(),
                    odds.matchId());
        }
        return stored;
    }
}
