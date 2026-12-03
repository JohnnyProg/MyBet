package pl.betstream.wallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WalletTest {

    private static final UUID USER_ID = UUID.randomUUID();

    private static Wallet wallet(String available, String reserved) {
        return Wallet.restore(USER_ID, new BigDecimal(available), new BigDecimal(reserved), 7);
    }

    @Test
    void openedWalletIsEmpty() {
        Wallet wallet = Wallet.open(USER_ID);

        assertThat(wallet.userId()).isEqualTo(USER_ID);
        assertThat(wallet.available()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.version()).isZero();
    }

    @Test
    void depositAddsToAvailableOnly() {
        Wallet wallet = wallet("20.00", "5.00").deposit(new BigDecimal("100"));

        assertThat(wallet.available()).isEqualTo(new BigDecimal("120.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("5.00"));
    }

    @Test
    void depositOfMaximumIsAccepted() {
        assertThat(Wallet.open(USER_ID).deposit(new BigDecimal("1000000.00")).available())
                .isEqualTo(new BigDecimal("1000000.00"));
    }

    @Test
    void reserveMovesExactStake() {
        Wallet wallet = wallet("100.00", "0.00").reserve(new BigDecimal("30"));

        assertThat(wallet.available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("30.00"));
    }

    @Test
    void reserveOfExactlyAvailableLeavesZero() {
        Wallet wallet = wallet("30.00", "10.00").reserve(new BigDecimal("30.00"));

        assertThat(wallet.available()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("40.00"));
    }

    @Test
    void insufficientFundsThrowAndLeaveWalletUnchanged() {
        Wallet wallet = wallet("20.00", "0.00");

        assertThatThrownBy(() -> wallet.reserve(new BigDecimal("30")))
                .isInstanceOf(InsufficientFundsException.class)
                .hasMessageContaining(USER_ID.toString());
        assertThat(wallet.available()).isEqualTo(new BigDecimal("20.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("0.00"));
    }

    // --- Settlement ---

    @Test
    void winReleasesTheStakeAndAddsThePayout() {
        Wallet wallet = wallet("70.00", "30.00").settleWin(new BigDecimal("30"), new BigDecimal("63"));

        assertThat(wallet.available()).isEqualTo(new BigDecimal("133.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.version()).isEqualTo(7);
    }

    @Test
    void lossRemovesTheStakeFromReservedOnly() {
        Wallet wallet = wallet("70.00", "30.00").settleLoss(new BigDecimal("30"));

        assertThat(wallet.available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.version()).isEqualTo(7);
    }

    @Test
    void otherReservationsStayReserved() {
        Wallet wallet = wallet("0.00", "50.00");

        assertThat(wallet.settleLoss(new BigDecimal("30")).reserved()).isEqualTo(new BigDecimal("20.00"));
        assertThat(wallet.settleWin(new BigDecimal("30"), new BigDecimal("45")).reserved())
                .isEqualTo(new BigDecimal("20.00"));
    }

    @Test
    void stakeAboveReservedThrowsAndLeavesWalletUnchanged() {
        Wallet wallet = wallet("100.00", "20.00");

        assertThatThrownBy(() -> wallet.settleLoss(new BigDecimal("30")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("has only 20.00 reserved, cannot release a stake of 30.00");
        assertThatThrownBy(() -> wallet.settleWin(new BigDecimal("30"), new BigDecimal("60")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("20.00"));
        assertThat(wallet.available()).isEqualTo(new BigDecimal("100.00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005"})
    void invalidSettlementAmountsAreRejectedByName(String amount) {
        Wallet wallet = wallet("0.00", "50.00");

        assertThatThrownBy(() -> wallet.settleLoss(new BigDecimal(amount)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("stake ");
        assertThatThrownBy(() -> wallet.settleWin(new BigDecimal(amount), BigDecimal.TEN))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("stake ");
        assertThatThrownBy(() -> wallet.settleWin(BigDecimal.TEN, new BigDecimal(amount)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("payout ");
    }

    @Test
    void operationsCarryTheVersion() {
        Wallet wallet = wallet("100.00", "0.00");

        assertThat(wallet.deposit(BigDecimal.TEN).version()).isEqualTo(7);
        assertThat(wallet.reserve(BigDecimal.TEN).version()).isEqualTo(7);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005", "1000000.01"})
    void invalidDepositAmountIsRejectedByName(String amount) {
        Wallet wallet = Wallet.open(USER_ID);

        assertThatThrownBy(() -> wallet.deposit(new BigDecimal(amount)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("amount ")
                .hasMessageContaining(amount);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005"})
    void invalidReserveAmountIsRejectedByName(String amount) {
        Wallet wallet = wallet("100.00", "0.00");

        assertThatThrownBy(() -> wallet.reserve(new BigDecimal(amount)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("amount ");
    }

    @Test
    void nullAmountIsRejected() {
        assertThatThrownBy(() -> Wallet.open(USER_ID).deposit(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void negativeBalancesCannotBeRestored() {
        assertThatThrownBy(() -> wallet("-0.01", "0")).hasMessageStartingWith("available ");
        assertThatThrownBy(() -> wallet("0", "-0.01")).hasMessageStartingWith("reserved ");
    }
}
