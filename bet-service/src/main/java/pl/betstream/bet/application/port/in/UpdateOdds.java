package pl.betstream.bet.application.port.in;

import java.util.UUID;
import pl.betstream.bet.domain.Odds;

/** Caches new odds of a match. */
public interface UpdateOdds {

    /**
     * Caches the odds if they are newer than the cached ones; older and equal versions, and already
     * processed events, are ignored. The event is recorded in {@code processed_events} in a
     * transaction around the cache write, so a failed write leaves it unrecorded for a retry.
     *
     * @return {@code true} if the cache now holds these odds
     */
    boolean update(UUID eventId, Odds odds);
}
