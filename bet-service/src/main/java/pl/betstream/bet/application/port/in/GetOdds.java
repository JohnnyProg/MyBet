package pl.betstream.bet.application.port.in;

import java.util.UUID;
import pl.betstream.bet.domain.Odds;
import pl.betstream.bet.domain.OddsNotFoundException;

/** Reads the latest odds of a match, from the cache only. */
public interface GetOdds {

    /** @throws OddsNotFoundException if no odds are cached for the match */
    Odds get(UUID matchId);
}
