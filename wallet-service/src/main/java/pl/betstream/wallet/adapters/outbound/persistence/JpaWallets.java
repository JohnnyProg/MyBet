package pl.betstream.wallet.adapters.outbound.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.StaleStateException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.wallet.application.ConcurrentWalletUpdateException;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.Wallet;

/** {@link Wallets} on {@code wallets} of wallet_db, with optimistic locking on {@code version}. */
@Repository
public class JpaWallets implements Wallets {

    @PersistenceContext
    private EntityManager entityManager;

    private final SpringDataWalletRepository wallets;

    public JpaWallets(SpringDataWalletRepository wallets) {
        this.wallets = wallets;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Wallet> find(UUID userId) {
        return wallets.findById(userId).map(WalletEntity::toDomain);
    }

    @Override
    @Transactional
    public void openIfMissing(UUID userId, Instant now) {
        wallets.insertIfMissing(userId, now);
    }

    /**
     * Updates the row only if its version is still the wallet's: a version read earlier in this
     * transaction is checked here, a concurrent commit since then by the {@code UPDATE ... WHERE
     * version = ?} of the flush. Flushed at once so a conflict surfaces here.
     */
    @Override
    @Transactional
    public void save(Wallet wallet) {
        WalletEntity entity = entityManager.find(WalletEntity.class, wallet.userId());
        if (entity == null) {
            throw new IllegalStateException("wallet of user " + wallet.userId() + " does not exist");
        }
        if (entity.version() != wallet.version()) {
            throw new ConcurrentWalletUpdateException(wallet.userId(), null);
        }
        entity.apply(wallet);
        try {
            entityManager.flush();
        } catch (OptimisticLockException | StaleStateException e) {
            throw new ConcurrentWalletUpdateException(wallet.userId(), e);
        }
    }
}
