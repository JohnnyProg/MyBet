package pl.betstream.wallet.application.port.in;

import java.util.UUID;
import pl.betstream.wallet.domain.Wallet;
import pl.betstream.wallet.domain.WalletNotFoundException;

/** Reads a user's wallet. */
public interface GetWallet {

    /** @throws WalletNotFoundException if the user has no wallet */
    Wallet get(UUID userId);
}
