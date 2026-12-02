package pl.betstream.bet.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.domain.Match;

/** Stored match catalog, in bet-service's own database. */
public interface MatchRepository {

    Optional<Match> findById(UUID id);

    /** Inserts or updates the match. */
    void save(Match match);

    /** All matches, ordered by kickoff time, then by id. */
    List<Match> findAllOrderedByKickoff();
}
