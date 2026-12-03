package pl.betstream.settlement.adapters.outbound.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.settlement.application.port.out.Matches;

/**
 * {@link Matches} on {@code matches} of settlement_db. The lock is a row lock ({@code SELECT … FOR
 * UPDATE}) on a row that is created first if missing ({@code INSERT … ON CONFLICT DO NOTHING}), so
 * even a match's very first event has a row to lock. Must run inside the caller's transaction.
 */
@Repository
public class JpaMatches implements Matches {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> lock(UUID matchId) {
        entityManager.createNativeQuery("INSERT INTO matches (match_id) VALUES (?1) ON CONFLICT DO NOTHING")
                .setParameter(1, matchId)
                .executeUpdate();
        @SuppressWarnings("unchecked")
        List<String> result = entityManager
                .createNativeQuery("SELECT result::text FROM matches WHERE match_id = ?1 FOR UPDATE")
                .setParameter(1, matchId)
                .getResultList();
        return Optional.ofNullable(result.get(0));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordResult(UUID matchId, String result, Instant finishedAt) {
        int updated = entityManager.createNativeQuery(
                        "UPDATE matches SET result = ?2, finished_at = ?3 WHERE match_id = ?1 AND result IS NULL")
                .setParameter(1, matchId)
                .setParameter(2, result)
                .setParameter(3, Timestamp.from(finishedAt))
                .executeUpdate();
        if (updated != 1) {
            throw new IllegalStateException("match " + matchId + " is not locked or already has a result");
        }
    }
}
