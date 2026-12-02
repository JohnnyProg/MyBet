package pl.betstream.bet.application.port.in;

import pl.betstream.bet.domain.Odds;

/** Caches new odds of a match. */
public interface UpdateOdds {

    /**
     * Caches the odds if they are newer than the cached ones; older and equal versions are ignored.
     *
     * @return {@code true} if the cache now holds these odds
     */
    boolean update(Odds odds);
}
