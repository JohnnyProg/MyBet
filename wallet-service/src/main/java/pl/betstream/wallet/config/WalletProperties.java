package pl.betstream.wallet.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of wallet-service, {@code betstream.wallet.*}.
 *
 * @param idempotency    how long idempotency keys are kept
 * @param conflictRetry  how optimistic-lock conflicts on a wallet are retried
 */
@ConfigurationProperties("betstream.wallet")
public record WalletProperties(Idempotency idempotency, ConflictRetry conflictRetry) {

    public WalletProperties {
        idempotency = idempotency == null ? new Idempotency(null, null) : idempotency;
        conflictRetry = conflictRetry == null ? new ConflictRetry(null, null, null, null) : conflictRetry;
    }

    /**
     * Retries of a reservation, settlement or deposit that lost an optimistic-lock conflict: exponential
     * pauses with random jitter, so competing operations on one wallet do not collide again in lockstep.
     *
     * @param maxAttempts     attempts in total, the first included (default 5)
     * @param initialInterval pause before the first retry (default 20ms)
     * @param multiplier      growth of the pause per retry (default 2.0)
     * @param maxInterval     longest pause (default 500ms)
     */
    public record ConflictRetry(Integer maxAttempts, Duration initialInterval, Double multiplier,
            Duration maxInterval) {

        public ConflictRetry {
            maxAttempts = maxAttempts == null ? 5 : maxAttempts;
            initialInterval = initialInterval == null ? Duration.ofMillis(20) : initialInterval;
            multiplier = multiplier == null ? 2.0 : multiplier;
            maxInterval = maxInterval == null ? Duration.ofMillis(500) : maxInterval;
            if (maxAttempts < 1 || multiplier < 1.0 || initialInterval.isNegative()
                    || maxInterval.compareTo(initialInterval) < 0) {
                throw new IllegalArgumentException("invalid betstream.wallet.conflict-retry settings");
            }
        }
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
