package pl.betstream.oddsfeed.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SimulatedMatchTest {

    private static final Instant T0 = Instant.parse("2026-12-02T12:00:00Z");
    private static final Duration PRE_MATCH = Duration.ofSeconds(30);
    private static final Duration DURATION = Duration.ofSeconds(120);
    private static final Duration INTERVAL = Duration.ofSeconds(3);

    private final Random random = new Random(42);

    private SimulatedMatch newMatch(Instant createdAt) {
        return SimulatedMatch.create(UUID.randomUUID(), "Home", "Away", createdAt,
                MatchSchedule.of(createdAt, PRE_MATCH, DURATION, INTERVAL), random);
    }

    private static List<MatchStatus> advanceAll(SimulatedMatch match, Instant now) {
        List<MatchStatus> transitions = new ArrayList<>();
        Optional<MatchStatus> next;
        while ((next = match.advance(now)).isPresent()) {
            transitions.add(next.get());
        }
        return transitions;
    }

    // --- lifecycle ---

    @Test
    void newMatchIsCreatedWithKickoffAfterPreMatchDelay() {
        SimulatedMatch match = newMatch(T0);

        assertThat(match.status()).isEqualTo(MatchStatus.CREATED);
        assertThat(match.kickoffAt()).isEqualTo(T0.plus(PRE_MATCH));
        assertThat(match.result()).isEmpty();
        assertThat(match.oddsVersion()).isZero();
    }

    @Test
    void transitionsHappenInOrderAtScheduledTimes() {
        SimulatedMatch match = newMatch(T0);

        assertThat(match.advance(T0.plus(PRE_MATCH).minusMillis(1))).isEmpty();
        assertThat(match.advance(T0.plus(PRE_MATCH))).contains(MatchStatus.STARTED);
        assertThat(match.advance(T0.plus(PRE_MATCH).plus(DURATION).minusMillis(1))).isEmpty();
        assertThat(match.advance(T0.plus(PRE_MATCH).plus(DURATION))).contains(MatchStatus.FINISHED);
        assertThat(match.result()).isPresent();
    }

    @Test
    void lateTickDoesNotSkipStarted() {
        SimulatedMatch match = newMatch(T0);
        Instant longAfterEnd = T0.plus(Duration.ofHours(1));

        assertThat(match.advance(longAfterEnd)).contains(MatchStatus.STARTED);
        assertThat(match.advance(longAfterEnd)).contains(MatchStatus.FINISHED);
        assertThat(match.advance(longAfterEnd)).isEmpty();
    }

    @Test
    void neverGoesBackwards() {
        SimulatedMatch match = newMatch(T0);
        advanceAll(match, T0.plus(Duration.ofHours(1)));
        MatchResult result = match.result().orElseThrow();

        assertThat(advanceAll(match, T0)).isEmpty();
        assertThat(advanceAll(match, T0.plus(PRE_MATCH))).isEmpty();
        assertThat(match.status()).isEqualTo(MatchStatus.FINISHED);
        assertThat(match.result()).contains(result);
    }

    @Test
    void eachTransitionHappensExactlyOnce() {
        SimulatedMatch match = newMatch(T0);
        List<MatchStatus> transitions = new ArrayList<>();

        for (Instant now = T0; now.isBefore(T0.plus(Duration.ofMinutes(5))); now = now.plusMillis(500)) {
            transitions.addAll(advanceAll(match, now));
        }

        assertThat(transitions).containsExactly(MatchStatus.STARTED, MatchStatus.FINISHED);
    }

    @Test
    void allResultsOccurOverManySeededMatches() {
        Set<MatchResult> results = EnumSet.noneOf(MatchResult.class);
        for (int i = 0; i < 100; i++) {
            SimulatedMatch match = newMatch(T0);
            advanceAll(match, T0.plus(Duration.ofHours(1)));
            results.add(match.result().orElseThrow());
        }

        assertThat(results).containsExactlyInAnyOrder(MatchResult.values());
    }

    // --- odds ---

    @Test
    void firstOddsAreDueAtCreationThenAtTheInterval() {
        SimulatedMatch match = newMatch(T0);

        assertThat(match.oddsDue(T0)).isTrue();
        match.nextOdds(T0);
        assertThat(match.oddsDue(T0.plus(INTERVAL).minusMillis(1))).isFalse();
        assertThat(match.oddsDue(T0.plus(INTERVAL))).isTrue();
    }

    @Test
    void versionsAre1234() {
        SimulatedMatch match = newMatch(T0);

        List<Long> versions = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            versions.add(match.nextOdds(T0.plus(INTERVAL.multipliedBy(i))).version());
        }

        assertThat(versions).containsExactly(1L, 2L, 3L, 4L);
        assertThat(match.oddsVersion()).isEqualTo(4);
    }

    @Test
    void versionsAreIndependentPerMatch() {
        SimulatedMatch first = newMatch(T0);
        SimulatedMatch second = newMatch(T0);

        first.nextOdds(T0);
        first.nextOdds(T0.plus(INTERVAL));
        first.nextOdds(T0.plus(INTERVAL.multipliedBy(2)));

        assertThat(second.nextOdds(T0).version()).isEqualTo(1);
        assertThat(second.nextOdds(T0.plus(INTERVAL)).version()).isEqualTo(2);
        assertThat(first.nextOdds(T0.plus(INTERVAL.multipliedBy(3))).version()).isEqualTo(4);
    }

    @Test
    void lateTickDoesNotProduceABurstOfOdds() {
        SimulatedMatch match = newMatch(T0);
        match.nextOdds(T0);
        Instant late = T0.plus(INTERVAL.multipliedBy(5));

        match.nextOdds(late);

        assertThat(match.oddsDue(late)).isFalse();
        assertThat(match.oddsDue(late.plus(INTERVAL))).isTrue();
    }

    @Test
    void noOddsAfterFinished() {
        SimulatedMatch match = newMatch(T0);
        Instant end = T0.plus(Duration.ofHours(1));
        advanceAll(match, end);

        assertThat(match.oddsDue(end)).isFalse();
        assertThatThrownBy(() -> match.nextOdds(end)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void teamsArePickedAsTwoDifferentNames() {
        for (int i = 0; i < 200; i++) {
            List<String> pair = Teams.pickPair(random);
            assertThat(pair).hasSize(2).doesNotHaveDuplicates();
            assertThat(Teams.NAMES).containsAll(pair);
        }
    }
}
