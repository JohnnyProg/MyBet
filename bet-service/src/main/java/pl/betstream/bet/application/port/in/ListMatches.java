package pl.betstream.bet.application.port.in;

import java.util.List;
import pl.betstream.bet.domain.Match;

/** Lists the match catalog. */
public interface ListMatches {

    /** All matches, ordered by kickoff time, then by id. */
    List<Match> list();
}
