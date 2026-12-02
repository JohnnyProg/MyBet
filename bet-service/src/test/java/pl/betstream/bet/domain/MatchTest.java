package pl.betstream.bet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class MatchTest {

    private static final UUID ID = UUID.randomUUID();
    private static final Instant KICKOFF = Instant.parse("2026-12-02T15:00:00Z");

    private static MatchSnapshot snapshot(MatchStatus status, MatchResult result) {
        return new MatchSnapshot(ID, "Lions", "Tigers", KICKOFF, status, result);
    }

    private static final MatchSnapshot CREATED = snapshot(MatchStatus.CREATED, null);
    private static final MatchSnapshot STARTED = snapshot(MatchStatus.STARTED, null);
    private static final MatchSnapshot FINISHED_1 = snapshot(MatchStatus.FINISHED, MatchResult.HOME_WIN);

    @Test
    void newMatchFromCreatedEvent() {
        Match match = Match.from(CREATED);

        assertThat(match.id()).isEqualTo(ID);
        assertThat(match.homeTeam()).isEqualTo("Lions");
        assertThat(match.awayTeam()).isEqualTo("Tigers");
        assertThat(match.kickoffAt()).isEqualTo(KICKOFF);
        assertThat(match.status()).isEqualTo(MatchStatus.CREATED);
        assertThat(match.result()).isEmpty();
    }

    @Test
    void finishWithResult() {
        Match match = Match.from(STARTED);

        boolean changed = match.apply(snapshot(MatchStatus.FINISHED, MatchResult.AWAY_WIN));

        assertThat(changed).isTrue();
        assertThat(match.status()).isEqualTo(MatchStatus.FINISHED);
        assertThat(match.result()).contains(MatchResult.AWAY_WIN);
    }

    @Test
    void firstEventSeenIsNotCreated() {
        Match match = Match.from(STARTED);

        assertThat(match.status()).isEqualTo(MatchStatus.STARTED);
        assertThat(match.homeTeam()).isEqualTo("Lions");
    }

    @Test
    void createdToFinishedSkippingStartedIsAllowed() {
        Match match = Match.from(CREATED);

        assertThat(match.apply(FINISHED_1)).isTrue();
        assertThat(match.status()).isEqualTo(MatchStatus.FINISHED);
    }

    @ParameterizedTest
    @EnumSource(MatchStatus.class)
    void duplicateEventLeavesStateUnchanged(MatchStatus status) {
        MatchSnapshot event = snapshot(status, status == MatchStatus.FINISHED ? MatchResult.HOME_WIN : null);
        Match match = Match.from(event);

        assertThat(match.apply(event)).isFalse();
        assertThat(match.snapshot()).isEqualTo(event);
    }

    @Test
    void staleEventsLeaveFinishedMatchUnchanged() {
        Match match = Match.from(FINISHED_1);

        assertThat(match.apply(STARTED)).isFalse();
        assertThat(match.apply(CREATED)).isFalse();
        assertThat(match.snapshot()).isEqualTo(FINISHED_1);
    }

    @Test
    void staleCreatedLeavesStartedMatchUnchanged() {
        Match match = Match.from(STARTED);

        assertThat(match.apply(CREATED)).isFalse();
        assertThat(match.status()).isEqualTo(MatchStatus.STARTED);
    }

    @Test
    void resultNeverChanges() {
        Match match = Match.from(FINISHED_1);

        assertThat(match.apply(snapshot(MatchStatus.FINISHED, MatchResult.DRAW))).isFalse();
        assertThat(match.result()).contains(MatchResult.HOME_WIN);
    }

    @Test
    void snapshotOfAnotherMatchIsRejected() {
        Match match = Match.from(CREATED);
        MatchSnapshot other = new MatchSnapshot(UUID.randomUUID(), "A", "B", KICKOFF, MatchStatus.STARTED, null);

        assertThatThrownBy(() -> match.apply(other)).isInstanceOf(IllegalArgumentException.class);
        assertThat(match.status()).isEqualTo(MatchStatus.CREATED);
    }

    @Test
    void resultOnlyWhenFinished() {
        assertThatThrownBy(() -> snapshot(MatchStatus.FINISHED, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> snapshot(MatchStatus.STARTED, MatchResult.DRAW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resultCodes() {
        assertThat(MatchResult.fromCode("1")).isEqualTo(MatchResult.HOME_WIN);
        assertThat(MatchResult.fromCode("X")).isEqualTo(MatchResult.DRAW);
        assertThat(MatchResult.fromCode("2")).isEqualTo(MatchResult.AWAY_WIN);
        assertThatThrownBy(() -> MatchResult.fromCode("x")).isInstanceOf(IllegalArgumentException.class);
    }
}
