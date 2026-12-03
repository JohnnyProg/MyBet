package pl.betstream.wallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LedgerEntryTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID BET_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    @Test
    void depositHasNoBetId() {
        LedgerEntry entry = LedgerEntry.deposit(ID, USER_ID, new BigDecimal("100"), NOW);

        assertThat(entry.type()).isEqualTo(LedgerEntryType.DEPOSIT);
        assertThat(entry.amount()).isEqualTo(new BigDecimal("100.00"));
        assertThat(entry.betId()).isEmpty();
        assertThat(entry.id()).isEqualTo(ID);
        assertThat(entry.userId()).isEqualTo(USER_ID);
        assertThat(entry.createdAt()).isEqualTo(NOW);
    }

    @Test
    void reservationCarriesBetId() {
        LedgerEntry entry = LedgerEntry.reservation(ID, USER_ID, BET_ID, new BigDecimal("30"), NOW);

        assertThat(entry.type()).isEqualTo(LedgerEntryType.RESERVE);
        assertThat(entry.amount()).isEqualTo(new BigDecimal("30.00"));
        assertThat(entry.betId()).contains(BET_ID);
    }

    @Test
    void payoutCarriesBetIdAndPayoutAmount() {
        LedgerEntry entry = LedgerEntry.payout(ID, USER_ID, BET_ID, new BigDecimal("63"), NOW);

        assertThat(entry.type()).isEqualTo(LedgerEntryType.PAYOUT);
        assertThat(entry.amount()).isEqualTo(new BigDecimal("63.00"));
        assertThat(entry.betId()).contains(BET_ID);
        assertThat(entry.userId()).isEqualTo(USER_ID);
        assertThat(entry.createdAt()).isEqualTo(NOW);
    }

    @Test
    void settlementLossCarriesBetIdAndStake() {
        LedgerEntry entry = LedgerEntry.settlementLoss(ID, USER_ID, BET_ID, new BigDecimal("30"), NOW);

        assertThat(entry.type()).isEqualTo(LedgerEntryType.SETTLEMENT_LOSS);
        assertThat(entry.amount()).isEqualTo(new BigDecimal("30.00"));
        assertThat(entry.betId()).contains(BET_ID);
    }

    @Test
    void payoutAboveTheDepositMaximumIsAllowed() {
        assertThat(LedgerEntry.payout(ID, USER_ID, BET_ID, new BigDecimal("999999990.00"), NOW).amount())
                .isEqualTo(new BigDecimal("999999990.00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005"})
    void invalidSettlementAmountIsRejectedByName(String amount) {
        assertThatThrownBy(() -> LedgerEntry.payout(ID, USER_ID, BET_ID, new BigDecimal(amount), NOW))
                .hasMessageStartingWith("amount ");
        assertThatThrownBy(() -> LedgerEntry.settlementLoss(ID, USER_ID, BET_ID, new BigDecimal(amount), NOW))
                .hasMessageStartingWith("amount ");
    }

    @Test
    void settlementEntriesWithoutBetIdAreRejected() {
        assertThatThrownBy(() -> LedgerEntry.payout(ID, USER_ID, null, BigDecimal.TEN, NOW))
                .isInstanceOf(NullPointerException.class)
                .hasMessageStartingWith("betId ");
        assertThatThrownBy(() -> LedgerEntry.settlementLoss(ID, USER_ID, null, BigDecimal.TEN, NOW))
                .isInstanceOf(NullPointerException.class)
                .hasMessageStartingWith("betId ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005"})
    void invalidAmountIsRejectedByName(String amount) {
        assertThatThrownBy(() -> LedgerEntry.deposit(ID, USER_ID, new BigDecimal(amount), NOW))
                .hasMessageStartingWith("amount ");
        assertThatThrownBy(() -> LedgerEntry.reservation(ID, USER_ID, BET_ID, new BigDecimal(amount), NOW))
                .hasMessageStartingWith("amount ");
    }

    @Test
    void depositAboveMaximumIsRejected() {
        assertThatThrownBy(() -> LedgerEntry.deposit(ID, USER_ID, new BigDecimal("1000000.01"), NOW))
                .hasMessageStartingWith("amount must be at most");
    }

    @Test
    void reservationWithoutBetIdIsRejected() {
        assertThatThrownBy(() -> LedgerEntry.reservation(ID, USER_ID, null, BigDecimal.TEN, NOW))
                .isInstanceOf(NullPointerException.class)
                .hasMessageStartingWith("betId ");
    }

    @Test
    void betIdMustMatchType() {
        assertThatThrownBy(() -> new LedgerEntry(ID, USER_ID, LedgerEntryType.DEPOSIT, BigDecimal.TEN,
                Optional.of(BET_ID), NOW)).hasMessageStartingWith("betId ");
        for (LedgerEntryType type : new LedgerEntryType[] {LedgerEntryType.RESERVE, LedgerEntryType.PAYOUT,
                LedgerEntryType.SETTLEMENT_LOSS}) {
            assertThatThrownBy(() -> new LedgerEntry(ID, USER_ID, type, BigDecimal.TEN, Optional.empty(), NOW))
                    .as(type.name())
                    .hasMessageStartingWith("betId ");
        }
    }
}
