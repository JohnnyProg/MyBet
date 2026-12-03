package pl.betstream.wallet.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.wallet.application.port.out.WalletSummary;
import pl.betstream.wallet.domain.Wallet;

/** Row of {@code wallets} (migration V1). Mapped to and from {@link Wallet}; JPA stays out of the domain. */
@Entity
@Table(name = "wallets")
public class WalletEntity {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal available;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal reserved;

    /** Optimistic lock: every update checks and increments it, so concurrent changes are never lost. */
    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected WalletEntity() {
        // for JPA
    }

    long version() {
        return version;
    }

    /** Copies the balances of {@code wallet}; the version is left to JPA. */
    void apply(Wallet wallet) {
        this.available = wallet.available();
        this.reserved = wallet.reserved();
    }

    /** Read model for listing wallets (includes the opening time, which the domain does not carry). */
    WalletSummary toSummary() {
        return new WalletSummary(userId, available, reserved, createdAt);
    }

    Wallet toDomain() {
        return Wallet.restore(userId, available, reserved, version);
    }
}
