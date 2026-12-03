package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    private final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();
    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final RecordMatchEventService service =
            new RecordMatchEventService(repository, processedEvents, transactions);

    private static MatchSnapshot snapshot(MatchStatus status, MatchResult result) {
        return new MatchSnapshot(ID, "Lions", "Tigers", KICKOFF, status, result);
    }

    @Test
    void createdEventForUnknownMatchStoresIt() {
        assertThat(service.record(UUID.randomUUID(), snapshot(MatchStatus.CREATED, null))).isTrue();

        assertThat(repository.stored(ID)).contains(snapshot(MatchStatus.CREATED, null));
    }

    @Test
    void finishedEventStoresStatusAndResult() {
        service.record(UUID.randomUUID(), snapshot(MatchStatus.STARTED, null));

        assertThat(service.record(UUID.randomUUID(), snapshot(MatchStatus.FINISHED, MatchResult.AWAY_WIN))).isTrue();

        assertThat(repository.stored(ID)).contains(snapshot(MatchStatus.FINISHED, MatchResult.AWAY_WIN));
    }

    @Test
    void firstEventSeenIsStarted() {
        service.record(UUID.randomUUID(), snapshot(MatchStatus.STARTED, null));

        assertThat(repository.stored(ID).orElseThrow().status()).isEqualTo(MatchStatus.STARTED);
        assertThat(repository.stored(ID).orElseThrow().homeTeam()).isEqualTo("Lions");
    }

    @Test
    void duplicateEventIsIgnoredWithoutWrite() {
        MatchSnapshot finished = snapshot(MatchStatus.FINISHED, MatchResult.HOME_WIN);
        service.record(UUID.randomUUID(), finished);
        int savesBefore = repository.saves;

        assertThat(service.record(UUID.randomUUID(), finished)).isFalse();

        assertThat(repository.saves).isEqualTo(savesBefore);
        assertThat(repository.stored(ID)).contains(finished);
    }

    @Test
    void staleEventIsIgnoredWithoutWrite() {
        service.record(UUID.randomUUID(), snapshot(MatchStatus.FINISHED, MatchResult.HOME_WIN));
        int savesBefore = repository.saves;

        assertThat(service.record(UUID.randomUUID(), snapshot(MatchStatus.STARTED, null))).isFalse();

        assertThat(repository.saves).isEqualTo(savesBefore);
        assertThat(repository.stored(ID).orElseThrow().status()).isEqualTo(MatchStatus.FINISHED);
    }

    // --- processed_events (Stage 6) ---

    @Test
    void sameEventIdIsAppliedOnce() {
        UUID event = UUID.randomUUID();
        service.record(event, snapshot(MatchStatus.CREATED, null));

        assertThat(service.record(event, snapshot(MatchStatus.STARTED, null))).isFalse();

        assertThat(repository.stored(ID).orElseThrow().status()).isEqualTo(MatchStatus.CREATED);
        assertThat(processedEvents.contains(event)).isTrue();
    }
}
