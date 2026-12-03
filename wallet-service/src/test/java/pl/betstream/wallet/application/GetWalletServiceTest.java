package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.domain.Wallet;
import pl.betstream.wallet.domain.WalletNotFoundException;

class GetWalletServiceTest {

    private final InMemoryWallets wallets = new InMemoryWallets();
    private final GetWalletService service = new GetWalletService(wallets);

    @Test
    void returnsTheStoredWallet() {
        UUID user = UUID.randomUUID();
        Wallet wallet = Wallet.restore(user, new BigDecimal("70"), new BigDecimal("30"), 3);
        wallets.put(wallet);

        assertThat(service.get(user)).isEqualTo(wallet);
    }

    @Test
    void unknownUserHasNoWallet() {
        UUID user = UUID.randomUUID();

        assertThatThrownBy(() -> service.get(user))
                .isInstanceOfSatisfying(WalletNotFoundException.class, e -> assertThat(e.userId()).isEqualTo(user));
    }
}
