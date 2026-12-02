package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;

class RecordMatchEventServiceTest {

    private static final UUID ID = UUID.randomUUID();
    private static final Instant KICKOFF = Instant.parse("2026-12-02T15:00:00Z");

    private final InMemoryMatchRepository repository = new InMemoryMatchRepository();
    private final RecordMatchEventService service = new RecordMatchEventService(repository);

    private static MatchSnapshot snapshot(MatchStatus status, MatchResult result) {
        return new MatchSnapshot(ID, "Lions", "Tigers", KICKOFF, status, result);
    }

    @Test
    void createdEventForUnknownMatchStoresIt() {
        assertThat(service.record(snapshot(MatchStatus.CREATED, null))).isTrue();

        assertThat(repository.stored(ID)).contains(snapshot(MatchStatus.CREATED, null));
    }

    @Test
    void finishedEventStoresStatusAndResult() {
        service.record(snapshot(MatchStatus.STARTED, null));

        assertThat(service.record(snapshot(MatchStatus.FINISHED, MatchResult.AWAY_WIN))).isTrue();

        assertThat(repository.stored(ID)).contains(snapshot(MatchStatus.FINISHED, MatchResult.AWAY_WIN));
    }

    @Test
    void firstEventSeenIsStarted() {
        service.record(snapshot(MatchStatus.STARTED, null));

        assertThat(repository.stored(ID).orElseThrow().status()).isEqualTo(MatchStatus.STARTED);
        assertThat(repository.stored(ID).orElseThrow().homeTeam()).isEqualTo("Lions");
    }

    @Test
    void duplicateEventIsIgnoredWithoutWrite() {
        MatchSnapshot finished = snapshot(MatchStatus.FINISHED, MatchResult.HOME_WIN);
        service.record(finished);
        int savesBefore = repository.saves;

        assertThat(service.record(finished)).isFalse();

        assertThat(repository.saves).isEqualTo(savesBefore);
        assertThat(repository.stored(ID)).contains(finished);
    }

    @Test
    void staleEventIsIgnoredWithoutWrite() {
        service.record(snapshot(MatchStatus.FINISHED, MatchResult.HOME_WIN));
        int savesBefore = repository.saves;

        assertThat(service.record(snapshot(MatchStatus.STARTED, null))).isFalse();

        assertThat(repository.saves).isEqualTo(savesBefore);
        assertThat(repository.stored(ID).orElseThrow().status()).isEqualTo(MatchStatus.FINISHED);
    }
}
