package pl.betstream.bet.application;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchSnapshot;

/** Stores copies, like a database: changing a loaded match does not change the stored one. */
class InMemoryMatchRepository implements MatchRepository {

    private final Map<UUID, MatchSnapshot> rows = new HashMap<>();
    int saves;

    @Override
    public Optional<Match> findById(UUID id) {
        return Optional.ofNullable(rows.get(id)).map(Match::from);
    }

    @Override
    public void save(Match match) {
        saves++;
        rows.put(match.id(), match.snapshot());
    }

    @Override
    public List<Match> findAllOrderedByKickoff() {
        return rows.values().stream()
                .sorted(Comparator.comparing(MatchSnapshot::kickoffAt).thenComparing(MatchSnapshot::matchId))
                .map(Match::from)
                .toList();
    }

    Optional<MatchSnapshot> stored(UUID id) {
        return Optional.ofNullable(rows.get(id));
    }
}
