package pl.betstream.bet.application.port.out;

import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.domain.Odds;

/** Latest odds per match. */
public interface OddsCache {

    /**
     * Stores the odds only if they supersede the cached ones ({@link Odds#supersedes}), as one
     * atomic compare-and-set.
     *
     * @return {@code true} if stored, {@code false} if the cached version is equal or newer
     */
    boolean saveIfNewer(Odds odds);

    Optional<Odds> find(UUID matchId);
}
