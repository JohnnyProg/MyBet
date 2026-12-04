package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.RejectionReason;

class RecordFundsOutcomeServiceTest {

    private static final UUID BET = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final InMemoryPlacedBets bets = new InMemoryPlacedBets();
    private final InMemoryAcceptedBets acceptedBets = new InMemoryAcceptedBets(transactions);
    private final RecordingBetStatusNotifier notifier = new RecordingBetStatusNotifier(transactions);
    private final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();
    private final InMemoryBetMetrics metrics = new InMemoryBetMetrics();
    private final RecordFundsOutcomeService service = new RecordFundsOutcomeService(bets, acceptedBets, notifier,
            processedEvents, transactions, metrics, Clock.fixed(NOW.plusMillis(1_500), ZoneOffset.UTC));

    @BeforeEach
    void pendingBet() {
        transactions.register(bets, acceptedBets, processedEvents);
        bets.put(Bet.restore(BET, UUID.randomUUID(), UUID.randomUUID(), MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), BetStatus.PENDING, Optional.empty(), NOW));
    }

    private Bet stored() {
        return bets.findById(BET).orElseThrow();
    }

    // --- Accepted ---

    @Test
    void fundsReservedAcceptsTheBetRecordsBetAcceptedAndNotifiesAfterCommit() {
        service.fundsReserved(UUID.randomUUID(), BET);

        assertThat(stored().status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(bets.updates).isEqualTo(1);
        assertThat(acceptedBets.recorded()).singleElement().satisfies(recorded -> {
            assertThat(recorded.bet()).isEqualTo(stored());
            assertThat(recorded.inTransaction()).isTrue();
        });
        assertThat(notifier.notifications()).singleElement().satisfies(notification -> {
            assertThat(notification.bet().status()).isEqualTo(BetStatus.ACCEPTED);
            assertThat(notification.afterCommit()).isTrue();
        });
        assertThat(transactions.committed).isEqualTo(1);
    }

    // --- Rejected ---

    @Test
    void fundsRejectedRejectsWithReasonWithoutBetAccepted() {
        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.INSUFFICIENT_FUNDS);

        assertThat(stored().status()).isEqualTo(BetStatus.REJECTED);
        assertThat(stored().rejectionReason()).contains(RejectionReason.INSUFFICIENT_FUNDS);
        assertThat(acceptedBets.recorded()).isEmpty();
        assertThat(notifier.notifications()).singleElement()
                .satisfies(n -> assertThat(n.bet().rejectionReason()).contains(RejectionReason.INSUFFICIENT_FUNDS));
    }

    // --- Repeats and contradictions ---

    @Test
    void duplicateFundsReservedChangesNothing() {
        service.fundsReserved(UUID.randomUUID(), BET);

        service.fundsReserved(UUID.randomUUID(), BET);

        assertThat(bets.updates).isEqualTo(1);
        assertThat(acceptedBets.recorded()).hasSize(1);
        assertThat(notifier.notifications()).hasSize(1);
    }

    @Test
    void duplicateFundsRejectedChangesNothing() {
        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.INSUFFICIENT_FUNDS);

        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.INSUFFICIENT_FUNDS);

        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
    }

    @Test
    void contradictingOutcomeIsIgnored() {
        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.INSUFFICIENT_FUNDS);

        service.fundsReserved(UUID.randomUUID(), BET);

        assertThat(stored().status()).isEqualTo(BetStatus.REJECTED);
        assertThat(acceptedBets.recorded()).isEmpty();
        assertThat(bets.updates).isEqualTo(1);
        assertThat(notifier.notifications()).hasSize(1);
    }

    @Test
    void contradictingRejectionOfAnAcceptedBetIsIgnored() {
        service.fundsReserved(UUID.randomUUID(), BET);

        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.WALLET_NOT_FOUND);

        assertThat(stored().status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(stored().rejectionReason()).isEmpty();
    }

    // --- Unknown bet ---

    @Test
    void unknownBetIsReportedAndChangesNothing() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> service.fundsReserved(UUID.randomUUID(), unknown))
                .isInstanceOfSatisfying(UnknownBetException.class, e -> assertThat(e.betId()).isEqualTo(unknown))
                .hasMessageContaining(unknown.toString());
        assertThat(bets.updates).isZero();
        assertThat(notifier.notifications()).isEmpty();
    }

    // --- Atomicity and notifier failures ---

    @Test
    void failingBetAcceptedLeavesTheBetPendingAndNotifiesNoOne() {
        acceptedBets.failure = new IllegalStateException("outbox down");

        assertThatThrownBy(() -> service.fundsReserved(UUID.randomUUID(), BET)).hasMessage("outbox down");

        assertThat(stored().status()).isEqualTo(BetStatus.PENDING);
        assertThat(notifier.notifications()).isEmpty();
        assertThat(transactions.rolledBack).isEqualTo(1);
    }

    @Test
    void failingNotifierNeverFailsTheDecision() {
        notifier.failure = new IllegalStateException("stream broken");

        service.fundsReserved(UUID.randomUUID(), BET);

        assertThat(stored().status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(acceptedBets.recorded()).hasSize(1);
    }

    // --- processed_events (Stage 6) ---

    @Test
    void sameEventTwiceRecordsOneBetAcceptedAndOneNotification() {
        UUID event = UUID.randomUUID();
        service.fundsReserved(event, BET);

        service.fundsReserved(event, BET);

        assertThat(bets.updates).isEqualTo(1);
        assertThat(acceptedBets.recorded()).hasSize(1);
        assertThat(notifier.notifications()).hasSize(1);
        assertThat(processedEvents.size()).isEqualTo(1);
    }

    @Test
    void failedDecisionIsNotRecordedAsProcessed() {
        UUID event = UUID.randomUUID();
        acceptedBets.failure = new IllegalStateException("outbox down");

        assertThatThrownBy(() -> service.fundsReserved(event, BET));

        assertThat(processedEvents.contains(event)).isFalse();
        service.fundsReserved(event, BET);
        assertThat(stored().status()).isEqualTo(BetStatus.ACCEPTED);
    }

    // --- Metrics (Stage 7, service-metrics "Bet decisions counted", "Bet decision latency measured") ---

    @Test
    void acceptedBetIsCountedOnceWithTheTimeSincePlacement() {
        service.fundsReserved(UUID.randomUUID(), BET);

        assertThat(metrics.decisions).containsExactly(
                new InMemoryBetMetrics.Decision("accepted", null, Duration.ofMillis(1_500)));
    }

    @Test
    void rejectedBetIsCountedWithItsReason() {
        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.WALLET_NOT_FOUND);

        assertThat(metrics.decisions).containsExactly(
                new InMemoryBetMetrics.Decision("rejected", RejectionReason.WALLET_NOT_FOUND, Duration.ofMillis(1_500)));
    }

    @Test
    void redeliveredAndRepeatedOutcomesAreNotCounted() {
        UUID eventId = UUID.randomUUID();
        service.fundsReserved(eventId, BET);

        service.fundsReserved(eventId, BET);
        service.fundsReserved(UUID.randomUUID(), BET);
        service.fundsRejected(UUID.randomUUID(), BET, RejectionReason.INSUFFICIENT_FUNDS);

        assertThat(metrics.decisions).hasSize(1);
    }

    @Test
    void failedDecisionIsNotCounted() {
        acceptedBets.failure = new IllegalStateException("outbox down");

        assertThatThrownBy(() -> service.fundsReserved(UUID.randomUUID(), BET)).isInstanceOf(IllegalStateException.class);

        assertThat(metrics.decisions).isEmpty();
    }
}
