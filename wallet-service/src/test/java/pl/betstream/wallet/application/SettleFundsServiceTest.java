package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.application.port.in.SettleFunds.BetResult;
import pl.betstream.wallet.application.port.in.SettleFunds.Outcome;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;
import pl.betstream.wallet.domain.Wallet;

class SettleFundsServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID BET = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T14:00:00Z");

    private final InMemoryWallets wallets = new InMemoryWallets();
    private final InMemoryLedger ledger = new InMemoryLedger();
    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();
    private final SettleFundsService service = new SettleFundsService(wallets, ledger, processedEvents,
            transactions, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void registerFakes() {
        transactions.register(wallets, ledger, processedEvents);
    }

    /** A wallet with the given balances, where {@code betId}'s stake of {@code stake} was reserved. */
    private void givenReserved(UUID betId, String available, String reserved, String stake) {
        wallets.put(Wallet.restore(USER, new BigDecimal(available), new BigDecimal(reserved), 0));
        ledger.append(LedgerEntry.reservation(UUID.randomUUID(), USER, betId, new BigDecimal(stake), NOW));
    }

    private Wallet wallet() {
        return wallets.find(USER).orElseThrow();
    }

    private long entries(LedgerEntryType type) {
        return ledger.entries().stream().filter(e -> e.type() == type).count();
    }

    @Test
    void wonBetReleasesStakeAndPaysOutWithOnePayoutEntry() {
        givenReserved(BET, "70", "30", "30");

        assertThat(service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("63.00"))).isEqualTo(Outcome.PAID_OUT);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("133.00"));
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(ledger.entries()).filteredOn(e -> e.type() == LedgerEntryType.PAYOUT).singleElement()
                .satisfies(entry -> {
                    assertThat(entry.amount()).isEqualTo(new BigDecimal("63.00"));
                    assertThat(entry.betId()).contains(BET);
                    assertThat(entry.userId()).isEqualTo(USER);
                    assertThat(entry.createdAt()).isEqualTo(NOW);
                });
        assertThat(transactions.committed).isEqualTo(1);
    }

    @Test
    void lostBetConsumesStakeWithOneLossEntry() {
        givenReserved(BET, "70", "30", "30");

        assertThat(service.settle(UUID.randomUUID(), BET, USER, BetResult.LOST, BigDecimal.ZERO)).isEqualTo(Outcome.LOSS_RECORDED);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(ledger.entries()).filteredOn(e -> e.type() == LedgerEntryType.SETTLEMENT_LOSS).singleElement()
                .satisfies(entry -> {
                    assertThat(entry.amount()).isEqualTo(new BigDecimal("30.00"));
                    assertThat(entry.betId()).contains(BET);
                });
    }

    @Test
    void otherReservationOfTheWalletStaysReserved() {
        UUID other = UUID.randomUUID();
        givenReserved(BET, "0", "50", "30");
        ledger.append(LedgerEntry.reservation(UUID.randomUUID(), USER, other, new BigDecimal("20"), NOW));

        service.settle(UUID.randomUUID(), BET, USER, BetResult.LOST, BigDecimal.ZERO);

        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("20.00"));
    }

    @Test
    void repeatedSettlementChangesNothing() {
        givenReserved(BET, "70", "30", "30");
        service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("63"));
        Wallet afterFirst = wallet();

        assertThat(service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("63")))
                .isEqualTo(Outcome.ALREADY_SETTLED);
        // Even a contradicting repeat changes nothing: the first settlement is final.
        assertThat(service.settle(UUID.randomUUID(), BET, USER, BetResult.LOST, BigDecimal.ZERO)).isEqualTo(Outcome.ALREADY_SETTLED);

        assertThat(wallet()).isEqualTo(afterFirst);
        assertThat(entries(LedgerEntryType.PAYOUT)).isEqualTo(1);
        assertThat(entries(LedgerEntryType.SETTLEMENT_LOSS)).isZero();
    }

    @Test
    void sameEventTwiceDoesNotDoubleThePayout() {
        givenReserved(BET, "0", "30", "30");
        UUID event = UUID.randomUUID();
        service.settle(event, BET, USER, BetResult.WON, new BigDecimal("60"));

        assertThat(service.settle(event, BET, USER, BetResult.WON, new BigDecimal("60")))
                .isEqualTo(Outcome.DUPLICATE_EVENT);

        assertThat(wallet().available()).isEqualTo(new BigDecimal("60.00"));
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(entries(LedgerEntryType.PAYOUT)).isEqualTo(1);
    }

    @Test
    void refusedSettlementIsNotRecordedAsProcessed() {
        wallets.put(Wallet.restore(USER, new BigDecimal("100"), BigDecimal.ZERO, 0));
        UUID event = UUID.randomUUID();

        assertThatThrownBy(() -> service.settle(event, BET, USER, BetResult.WON, new BigDecimal("63")))
                .isInstanceOf(NoReservationException.class);
        assertThat(processedEvents.contains(event)).isFalse();
    }

    @Test
    void betWithoutReservationIsRefusedAndChangesNothing() {
        wallets.put(Wallet.restore(USER, new BigDecimal("100"), BigDecimal.ZERO, 0));

        assertThatThrownBy(() -> service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("63")))
                .isInstanceOf(NoReservationException.class)
                .hasMessageContaining(BET.toString());

        assertThat(wallet().available()).isEqualTo(new BigDecimal("100.00"));
        assertThat(ledger.entries()).isEmpty();
    }

    @Test
    void reservationOfAnotherUserIsRefused() {
        givenReserved(BET, "70", "30", "30");
        UUID stranger = UUID.randomUUID();
        wallets.put(Wallet.restore(stranger, BigDecimal.ZERO, BigDecimal.ZERO, 0));

        assertThatThrownBy(() -> service.settle(UUID.randomUUID(), BET, stranger, BetResult.WON, new BigDecimal("63")))
                .isInstanceOf(NoReservationException.class);

        assertThat(wallets.find(stranger).orElseThrow().available()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("30.00"));
    }

    @Test
    void stakeComesFromTheReservationNotFromThePayout() {
        // Reserved 30 of 80; a payout of 31 must still release exactly 30.
        givenReserved(BET, "0", "80", "30");

        service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("31"));

        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("50.00"));
        assertThat(wallet().available()).isEqualTo(new BigDecimal("31.00"));
    }

    @Test
    void concurrentWalletUpdateRollsBackAndCanBeRetried() {
        givenReserved(BET, "70", "30", "30");
        wallets.saveFailure = new ConcurrentWalletUpdateException(USER, null);

        assertThatThrownBy(() -> service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("63")))
                .isInstanceOf(ConcurrentWalletUpdateException.class);
        assertThat(entries(LedgerEntryType.PAYOUT)).isZero();
        assertThat(transactions.rolledBack).isEqualTo(1);

        assertThat(service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, new BigDecimal("63"))).isEqualTo(Outcome.PAID_OUT);
        assertThat(wallet().available()).isEqualTo(new BigDecimal("133.00"));
    }

    @Test
    void invalidPayoutOfAWinIsRejected() {
        givenReserved(BET, "70", "30", "30");

        assertThatThrownBy(() -> service.settle(UUID.randomUUID(), BET, USER, BetResult.WON, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout ");
        assertThat(wallet().reserved()).isEqualTo(new BigDecimal("30.00"));
    }
}
