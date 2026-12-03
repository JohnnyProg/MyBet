package pl.betstream.wallet.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of deposits, {@code betstream.wallet.*}.
 *
 * @param idempotency how long idempotency keys are kept
 */
@ConfigurationProperties("betstream.wallet")
public record WalletProperties(Idempotency idempotency) {

    public WalletProperties {
        idempotency = idempotency == null ? new Idempotency(null, null) : idempotency;
    }

    /**
     * @param ttl           how long the result of a deposit is replayed (default 24h)
     * @param inProgressTtl how long a deposit in progress holds its key (default 30s)
     */
    public record Idempotency(Duration ttl, Duration inProgressTtl) {

        public Idempotency {
            ttl = ttl == null ? Duration.ofHours(24) : ttl;
            inProgressTtl = inProgressTtl == null ? Duration.ofSeconds(30) : inProgressTtl;
            if (ttl.toSeconds() < 1 || inProgressTtl.toSeconds() < 1) {
                throw new IllegalArgumentException("betstream.wallet.idempotency TTLs must be at least 1 second");
            }
        }
    }
}
