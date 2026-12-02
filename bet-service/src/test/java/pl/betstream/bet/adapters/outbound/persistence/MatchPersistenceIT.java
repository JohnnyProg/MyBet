package pl.betstream.bet.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import pl.betstream.bet.TestcontainersConfiguration;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;

/** Flyway migration and the JPA adapter against PostgreSQL. Each test rolls back. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.Postgres.class, JpaMatchRepository.class})
class MatchPersistenceIT {

    @Autowired
    private JpaMatchRepository repository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbc;

    private static Match match(UUID id, String kickoff, MatchStatus status, MatchResult result) {
        return Match.from(new MatchSnapshot(id, "Lions", "Tigers", Instant.parse(kickoff), status, result));
    }

    /** Forces the next read to go to the database instead of the persistence context. */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    void flywayCreatedMatchesTable() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class);
        String table = jdbc.queryForObject("SELECT to_regclass('public.matches')::text", String.class);

        assertThat(applied).isEqualTo(1);
        assertThat(table).isEqualTo("matches");
    }

    @Test
    void saveAndFindRoundTrip() {
        UUID id = UUID.randomUUID();
        Match match = match(id, "2026-12-02T15:00:00.123Z", MatchStatus.CREATED, null);

        repository.save(match);
        flushAndClear();

        assertThat(repository.findById(id)).hasValueSatisfying(
                found -> assertThat(found.snapshot()).isEqualTo(match.snapshot()));
    }

    @Test
    void updateStoresStatusAndResult() {
        UUID id = UUID.randomUUID();
        repository.save(match(id, "2026-12-02T15:00:00Z", MatchStatus.STARTED, null));
        flushAndClear();

        Match stored = repository.findById(id).orElseThrow();
        stored.apply(new MatchSnapshot(id, "Lions", "Tigers", Instant.parse("2026-12-02T15:00:00Z"),
                MatchStatus.FINISHED, MatchResult.DRAW));
        repository.save(stored);
        flushAndClear();

        Match finished = repository.findById(id).orElseThrow();
        assertThat(finished.status()).isEqualTo(MatchStatus.FINISHED);
        assertThat(finished.result()).contains(MatchResult.DRAW);
        assertThat(jdbc.queryForObject("SELECT result FROM matches WHERE id = ?", String.class, id)).isEqualTo("X");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM matches WHERE id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void unknownIdIsEmpty() {
        assertThat(repository.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void listIsOrderedByKickoffThenId() {
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID third = UUID.fromString("00000000-0000-0000-0000-000000000003");
        repository.save(match(third, "2026-12-02T16:00:00Z", MatchStatus.CREATED, null));
        repository.save(match(second, "2026-12-02T15:00:00Z", MatchStatus.CREATED, null));
        repository.save(match(first, "2026-12-02T15:00:00Z", MatchStatus.FINISHED, MatchResult.HOME_WIN));
        flushAndClear();

        assertThat(repository.findAllOrderedByKickoff()).extracting(Match::id).containsExactly(first, second, third);
    }

    @Test
    void checkConstraintRejectsResultWithoutFinishedStatus() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO matches (id, home_team, away_team, kickoff_at, status, result, updated_at)
                VALUES (?, 'A', 'B', now(), 'STARTED', '1', now())""", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("result_only_when_finished");
    }

    @Test
    void checkConstraintRejectsFinishedWithoutResult() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO matches (id, home_team, away_team, kickoff_at, status, result, updated_at)
                VALUES (?, 'A', 'B', now(), 'FINISHED', NULL, now())""", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("result_only_when_finished");
    }
}
