package pl.betstream.wallet.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.wallet.domain.Wallet;

/** Wallets in wallet-service's own database. Calls join the caller's {@link Transactions transaction}. */
public interface Wallets {

    Optional<Wallet> find(UUID userId);

    /** Creates an empty wallet for the user unless one exists; safe under concurrent calls. */
    void openIfMissing(UUID userId, Instant now);

    /**
     * Stores the wallet's balances if it is still at the version it was read with.
     *
     * @throws pl.betstream.wallet.application.ConcurrentWalletUpdateException if it was changed since
     */
    void save(Wallet wallet);
}
