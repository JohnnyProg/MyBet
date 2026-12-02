package pl.betstream.bet.adapters.outbound.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.domain.Match;

/** {@link MatchRepository} on the {@code matches} table of bet_db. */
@Repository
public class JpaMatchRepository implements MatchRepository {

    private final SpringDataMatchRepository entities;

    public JpaMatchRepository(SpringDataMatchRepository entities) {
        this.entities = entities;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Match> findById(UUID id) {
        return entities.findById(id).map(MatchEntity::toDomain);
    }

    @Override
    @Transactional
    public void save(Match match) {
        MatchEntity entity = entities.findById(match.id()).orElseGet(() -> new MatchEntity(match.id()));
        entity.copyFrom(match, Instant.now());
        entities.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Match> findAllOrderedByKickoff() {
        return entities.findAllByOrderByKickoffAtAscIdAsc().stream().map(MatchEntity::toDomain).toList();
    }
}
