package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetOutcome;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.RejectionReason;

class RecordSettlementServiceTest {

    private static final UUID BET = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");
    private static final BigDecimal PAYOUT = new BigDecimal("105.00");

    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final InMemoryPlacedBets bets = new InMemoryPlacedBets();
    private final RecordingBetStatusNotifier notifier = new RecordingBetStatusNotifier(transactions);
    private final InMemoryLeaderboard leaderboard = new InMemoryLeaderboard(transactions);
    private final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();
    private final RecordSettlementService service =
            new RecordSettlementService(bets, notifier, leaderboard, processedEvents, transactions);

    @BeforeEach
    void registerFakes() {
        transactions.register(bets, processedEvents);
    }

    private void storedAs(BetStatus status, Optional<RejectionReason> reason) {
        bets.put(Bet.restore(BET, USER, UUID.randomUUID(), MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), status, reason, NOW));
    }

    private Bet stored() {
        return bets.findById(BET).orElseThrow();
    }

    // --- Bet won / lost ---

    @Test
    void wonBetIsStoredNotifiedAfterCommitAndCounted() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());

        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        assertThat(stored().status()).isEqualTo(BetStatus.WON);
        assertThat(stored().payout()).contains(PAYOUT);
        assertThat(bets.updates).isEqualTo(1);
        assertThat(transactions.committed).isEqualTo(1);
        assertThat(notifier.notifications()).singleElement().satisfies(n -> {
            assertThat(n.bet().status()).isEqualTo(BetStatus.WON);
            assertThat(n.bet().payout()).contains(PAYOUT);
            assertThat(n.afterCommit()).isTrue();
        });
        assertThat(leaderboard.calls).singleElement()
                .isEqualTo(new InMemoryLeaderboard.Call(BET, USER, PAYOUT, true));
        assertThat(leaderboard.scores).containsEntry(USER, PAYOUT);
    }

    @Test
    void lostBetIsStoredAndNotifiedButNotCounted() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());

        service.settled(UUID.randomUUID(), BET, BetOutcome.LOST, BigDecimal.ZERO);

        assertThat(stored().status()).isEqualTo(BetStatus.LOST);
        assertThat(stored().payout()).contains(new BigDecimal("0.00"));
        assertThat(notifier.notifications()).singleElement()
                .satisfies(n -> assertThat(n.bet().status()).isEqualTo(BetStatus.LOST));
        assertThat(leaderboard.calls).isEmpty();
    }

    // --- Repeats ---

    @Test
    void repeatedWinChangesNothingNotifiesNoOneButIsOfferedToTheLeaderboardAgain() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, new BigDecimal("105"));

        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(leaderboard.calls).hasSize(2);
        assertThat(leaderboard.scores).containsEntry(USER, PAYOUT);
    }

    @Test
    void repeatedLossChangesNothing() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        service.settled(UUID.randomUUID(), BET, BetOutcome.LOST, BigDecimal.ZERO);

        service.settled(UUID.randomUUID(), BET, BetOutcome.LOST, BigDecimal.ZERO);

        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(leaderboard.calls).isEmpty();
    }

    @Test
    void leaderboardFailureKeepsTheStatusAndARedeliveryCountsTheWinOnce() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        leaderboard.failure = new ServiceUnavailableException("Redis down", new RedisConnectionFailureException("x"));

        assertThatThrownBy(() -> service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThat(stored().status()).as("the status was committed before Redis").isEqualTo(BetStatus.WON);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(leaderboard.scores).isEmpty();

        leaderboard.failure = null;
        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        assertThat(leaderboard.scores).containsEntry(USER, PAYOUT);
        assertThat(notifier.notifications()).as("the redelivery is a repeat").hasSize(1);
    }

    // --- Ignored settlements ---

    @Test
    void contradictingSettlementIsIgnoredAndNotCounted() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        service.settled(UUID.randomUUID(), BET, BetOutcome.LOST, BigDecimal.ZERO);

        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        assertThat(stored().status()).isEqualTo(BetStatus.LOST);
        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(leaderboard.calls).isEmpty();
    }

    @Test
    void winWithAnotherPayoutIsIgnoredAndNotCountedAgain() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, new BigDecimal("999.00"));

        assertThat(stored().payout()).contains(PAYOUT);
        assertThat(leaderboard.calls).hasSize(1);
    }

    @Test
    void settlementOfARejectedBetIsIgnored() {
        storedAs(BetStatus.REJECTED, Optional.of(RejectionReason.INSUFFICIENT_FUNDS));

        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        assertThat(stored().status()).isEqualTo(BetStatus.REJECTED);
        assertThat(bets.updates).isZero();
        assertThat(notifier.notifications()).isEmpty();
        assertThat(leaderboard.calls).isEmpty();
    }

    @Test
    void settlementOfAPendingBetIsIgnored() {
        storedAs(BetStatus.PENDING, Optional.empty());

        service.settled(UUID.randomUUID(), BET, BetOutcome.LOST, BigDecimal.ZERO);

        assertThat(stored().status()).isEqualTo(BetStatus.PENDING);
        assertThat(notifier.notifications()).isEmpty();
    }

    @Test
    void unknownBetIsReported() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> service.settled(UUID.randomUUID(), unknown, BetOutcome.WON, PAYOUT))
                .isInstanceOfSatisfying(UnknownBetException.class, e -> assertThat(e.betId()).isEqualTo(unknown));
        assertThat(notifier.notifications()).isEmpty();
        assertThat(leaderboard.calls).isEmpty();
    }

    @Test
    void payoutNotFittingTheOutcomeIsRejectedAndChangesNothing() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());

        assertThatThrownBy(() -> service.settled(UUID.randomUUID(), BET, BetOutcome.LOST, BigDecimal.TEN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(stored().status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(transactions.rolledBack).isEqualTo(1);
    }

    @Test
    void failingNotifierNeverFailsTheSettlementNorSkipsTheLeaderboard() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        notifier.failure = new IllegalStateException("stream broken");

        service.settled(UUID.randomUUID(), BET, BetOutcome.WON, PAYOUT);

        assertThat(stored().status()).isEqualTo(BetStatus.WON);
        assertThat(leaderboard.scores).containsEntry(USER, PAYOUT);
    }

    // --- processed_events (Stage 6) ---

    @Test
    void sameEventTwiceIsNotifiedOnceButStillHealsTheLeaderboard() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        UUID event = UUID.randomUUID();
        leaderboard.failure = new ServiceUnavailableException("Redis down", null);
        assertThatThrownBy(() -> service.settled(event, BET, BetOutcome.WON, PAYOUT));
        leaderboard.failure = null;

        service.settled(event, BET, BetOutcome.WON, PAYOUT);

        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(leaderboard.scores).containsEntry(USER, PAYOUT);
        assertThat(processedEvents.contains(event)).isTrue();
    }

    @Test
    void sameEventTwiceChangesNothingEvenIfItWouldContradict() {
        storedAs(BetStatus.ACCEPTED, Optional.empty());
        UUID event = UUID.randomUUID();
        service.settled(event, BET, BetOutcome.LOST, BigDecimal.ZERO);

        service.settled(event, BET, BetOutcome.LOST, BigDecimal.ZERO);

        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(processedEvents.size()).isEqualTo(1);
    }

    @Test
    void unknownBetIsNotRecordedAsProcessed() {
        UUID event = UUID.randomUUID();

        assertThatThrownBy(() -> service.settled(event, UUID.randomUUID(), BetOutcome.WON, PAYOUT))
                .isInstanceOf(UnknownBetException.class);
        assertThat(processedEvents.contains(event)).isFalse();
    }
}
