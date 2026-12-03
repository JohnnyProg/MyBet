package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.Wallet;
import pl.betstream.wallet.domain.WalletNotFoundException;

class GetLedgerServiceTest {

    private static final UUID USER = UUID.randomUUID();

    private final InMemoryWallets wallets = new InMemoryWallets();
    private final InMemoryLedger ledger = new InMemoryLedger();
    private final GetLedgerService service = new GetLedgerService(wallets, ledger);

    @Test
    void entriesNewestFirstWithLimit() {
        wallets.put(Wallet.restore(USER, new BigDecimal("70"), new BigDecimal("30"), 2));
        LedgerEntry deposit = LedgerEntry.deposit(UUID.randomUUID(), USER, new BigDecimal("100"),
                Instant.parse("2026-12-03T10:00:00Z"));
        LedgerEntry reserve = LedgerEntry.reservation(UUID.randomUUID(), USER, UUID.randomUUID(),
                new BigDecimal("30"), Instant.parse("2026-12-03T10:01:00Z"));
        ledger.append(deposit);
        ledger.append(reserve);
        ledger.append(LedgerEntry.deposit(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("5"),
                Instant.parse("2026-12-03T10:02:00Z")));

        assertThat(service.entries(USER, 100)).containsExactly(reserve, deposit);
        assertThat(service.entries(USER, 1)).containsExactly(reserve);
    }

    @Test
    void walletWithoutEntriesIsEmpty() {
        wallets.put(Wallet.restore(USER, BigDecimal.ZERO, BigDecimal.ZERO, 0));

        assertThat(service.entries(USER, 100)).isEmpty();
    }

    @Test
    void unknownUserHasNoWallet() {
        assertThatThrownBy(() -> service.entries(USER, 100))
                .isInstanceOfSatisfying(WalletNotFoundException.class, e -> assertThat(e.userId()).isEqualTo(USER));
    }

    @Test
    void rejectsLimitOutOfRange() {
        wallets.put(Wallet.restore(USER, BigDecimal.ZERO, BigDecimal.ZERO, 0));

        assertThatThrownBy(() -> service.entries(USER, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.entries(USER, 501)).isInstanceOf(IllegalArgumentException.class);
    }
}
