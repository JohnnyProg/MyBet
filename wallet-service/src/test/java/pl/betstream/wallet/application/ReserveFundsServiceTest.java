package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.application.InMemoryFundsOutcomes.Outcome;
import pl.betstream.wallet.application.port.in.ReserveFunds;
import pl.betstream.wallet.application.port.out.FundsOutcomes.RejectionReason;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;
import pl.betstream.wallet.domain.Wallet;

class ReserveFundsServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID BET = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    private final InMemoryWallets wallets = new InMemoryWallets();
    private final InMemoryLedger ledger = new InMemoryLedger();
    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final InMemoryFundsOutcomes outcomes = new InMemoryFundsOutcomes(transactions);
    private final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();
    private final ReserveFundsService service = new ReserveFundsService(wallets, ledger, outcomes, processedEvents,
            transactions, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void registerFakes() {
        transactions.register(wallets, ledger, outcomes, processedEvents);
    }

    private void givenWallet(String available) {
        wallets.put(Wallet.restore(USER, new BigDecimal(available), BigDecimal.ZERO, 0));
    }

    private Wallet wallet() {
        return wallets.find(USER).orElseThrow();
    }

    @Test
    void enoughFundsReserveTheStakeWithLedgerEntryAndOutcomeInOneTransaction() {
        givenWallet("100");

        assertThat(service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30"))).isEqualTo(ReserveFunds.Outcome.RESERVED);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("30.00"));
        assertThat(ledger.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.type()).isEqualTo(LedgerEntryType.RESERVE);
            assertThat(entry.betId()).contains(BET);
            assertThat(entry.userId()).isEqualTo(USER);
            assertThat(entry.amount()).isEqualTo(new BigDecimal("30.00"));
            assertThat(entry.createdAt()).isEqualTo(NOW);
        });
        assertThat(outcomes.outcomes()).containsExactly(
                new Outcome(BET, USER, new BigDecimal("30"), Optional.empty(), true));
        assertThat(transactions.committed).isEqualTo(1);
    }

    @Test
    void exactlyEnoughFundsLeaveZeroAvailable() {
        givenWallet("30");

        assertThat(service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30"))).isEqualTo(ReserveFunds.Outcome.RESERVED);
        assertThat(wallet().available()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    void insufficientFundsAreRejectedWithoutChangingWalletOrLedger() {
        givenWallet("20");

        assertThat(service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.REJECTED_INSUFFICIENT_FUNDS);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("20.00"));
        assertThat(wallet().version()).isZero();
        assertThat(ledger.entries()).isEmpty();
        assertThat(outcomes.outcomes()).containsExactly(new Outcome(BET, USER, new BigDecimal("30"),
                Optional.of(RejectionReason.INSUFFICIENT_FUNDS), true));
    }

    @Test
    void userWithoutWalletIsRejectedAndGetsNoWallet() {
        assertThat(service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.REJECTED_WALLET_NOT_FOUND);

        assertThat(wallets.find(USER)).isEmpty();
        assertThat(ledger.entries()).isEmpty();
        assertThat(outcomes.outcomes()).containsExactly(new Outcome(BET, USER, new BigDecimal("30"),
                Optional.of(RejectionReason.WALLET_NOT_FOUND), true));
    }

    @Test
    void duplicateDeliveryChangesNothingAndRecordsNoOutcome() {
        givenWallet("100");
        service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30"));

        assertThat(service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.ALREADY_RESERVED);

        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("30.00"));
        assertThat(ledger.entries()).hasSize(1);
        assertThat(outcomes.outcomes()).hasSize(1);
    }

    @Test
    void sameEventTwiceIsADuplicateAndChangesNothing() {
        givenWallet("100");
        UUID event = UUID.randomUUID();
        service.reserve(event, BET, USER, new BigDecimal("30"));

        assertThat(service.reserve(event, BET, USER, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.DUPLICATE_EVENT);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(ledger.entries()).hasSize(1);
        assertThat(outcomes.outcomes()).hasSize(1);
        assertThat(processedEvents.size()).isEqualTo(1);
    }

    @Test
    void rejectionIsRecordedAsProcessedToo() {
        UUID event = UUID.randomUUID();
        service.reserve(event, BET, USER, new BigDecimal("30"));

        assertThat(processedEvents.contains(event)).isTrue();
        assertThat(service.reserve(event, BET, USER, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.DUPLICATE_EVENT);
        assertThat(outcomes.outcomes()).hasSize(1);
    }

    @Test
    void failedProcessingDoesNotRecordTheEventSoItCanBeRetried() {
        givenWallet("100");
        UUID event = UUID.randomUUID();
        outcomes.failure = new IllegalStateException("outbox down");
        assertThatThrownBy(() -> service.reserve(event, BET, USER, new BigDecimal("30")));
        assertThat(processedEvents.contains(event)).isFalse();

        outcomes.failure = null;
        assertThat(service.reserve(event, BET, USER, new BigDecimal("30"))).isEqualTo(ReserveFunds.Outcome.RESERVED);
    }

    @Test
    void failingOutcomeRollsBackWalletAndLedger() {
        givenWallet("100");
        outcomes.failure = new IllegalStateException("outbox down");

        assertThatThrownBy(() -> service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30"))).hasMessage("outbox down");

        assertThat(wallet().available()).isEqualTo(new BigDecimal("100.00"));
        assertThat(ledger.hasReservation(BET)).isFalse();
        assertThat(transactions.rolledBack).isEqualTo(1);
    }

    @Test
    void concurrentUpdateRollsBackAndPropagatesForRetry() {
        givenWallet("100");
        wallets.saveFailure = new ConcurrentWalletUpdateException(USER, null);

        assertThatThrownBy(() -> service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30")))
                .isInstanceOf(ConcurrentWalletUpdateException.class);
        assertThat(ledger.entries()).isEmpty();
        assertThat(outcomes.outcomes()).isEmpty();

        assertThat(service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("30"))).isEqualTo(ReserveFunds.Outcome.RESERVED);
    }

    @Test
    void secondBetOnSameFundsIsRejected() {
        givenWallet("100");
        UUID otherBet = UUID.randomUUID();

        service.reserve(UUID.randomUUID(), BET, USER, new BigDecimal("60"));
        assertThat(service.reserve(UUID.randomUUID(), otherBet, USER, new BigDecimal("60")))
                .isEqualTo(ReserveFunds.Outcome.REJECTED_INSUFFICIENT_FUNDS);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("40.00"));
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("60.00"));
        assertThat(ledger.entries()).extracting(LedgerEntry::betId).containsExactly(Optional.of(BET));
    }
}
