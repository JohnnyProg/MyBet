package pl.betstream.wallet.application;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.Wallet;

/** Same semantics as the JPA adapter: {@code save} checks and increments the version. */
class InMemoryWallets implements Wallets, InMemoryTransactions.Participant {

    private Map<UUID, Wallet> wallets = new HashMap<>();
    /** Thrown by the next {@code save} instead of saving, then cleared. */
    RuntimeException saveFailure;
    int saves;

    @Override
    public Optional<Wallet> find(UUID userId) {
        return Optional.ofNullable(wallets.get(userId));
    }

    @Override
    public void openIfMissing(UUID userId, Instant now) {
        wallets.putIfAbsent(userId, Wallet.open(userId));
    }

    @Override
    public void save(Wallet wallet) {
        if (saveFailure != null) {
            RuntimeException failure = saveFailure;
            saveFailure = null;
            throw failure;
        }
        Wallet stored = wallets.get(wallet.userId());
        if (stored == null) {
            throw new IllegalStateException("wallet of user " + wallet.userId() + " does not exist");
        }
        if (stored.version() != wallet.version()) {
            throw new ConcurrentWalletUpdateException(wallet.userId(), null);
        }
        wallets.put(wallet.userId(),
                Wallet.restore(wallet.userId(), wallet.available(), wallet.reserved(), wallet.version() + 1));
        saves++;
    }

    /** Puts a wallet as stored, e.g. as test setup. */
    void put(Wallet wallet) {
        wallets.put(wallet.userId(), wallet);
    }

    @Override
    public Object snapshot() {
        return new HashMap<>(wallets);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        wallets = new HashMap<>((Map<UUID, Wallet>) snapshot);
    }
}
