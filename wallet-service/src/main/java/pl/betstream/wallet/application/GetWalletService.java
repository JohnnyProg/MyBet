package pl.betstream.wallet.application;

import java.util.Objects;
import java.util.UUID;
import pl.betstream.wallet.application.port.in.GetWallet;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.Wallet;
import pl.betstream.wallet.domain.WalletNotFoundException;

public class GetWalletService implements GetWallet {

    private final Wallets wallets;

    public GetWalletService(Wallets wallets) {
        this.wallets = Objects.requireNonNull(wallets, "wallets must not be null");
    }

    @Override
    public Wallet get(UUID userId) {
        return wallets.find(userId).orElseThrow(() -> new WalletNotFoundException(userId));
    }
}
