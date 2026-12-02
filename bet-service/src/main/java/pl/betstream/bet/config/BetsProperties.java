package pl.betstream.bet.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of bet placement, {@code betstream.bets.*}.
 *
 * @param rateLimit   per-user request limit
 * @param idempotency how long idempotency keys are kept
 */
@ConfigurationProperties("betstream.bets")
public record BetsProperties(RateLimit rateLimit, Idempotency idempotency) {

    public BetsProperties {
        rateLimit = rateLimit == null ? new RateLimit(null) : rateLimit;
        idempotency = idempotency == null ? new Idempotency(null, null) : idempotency;
    }

    /** @param perSecond {@code POST /bets} requests allowed per user per second (default 5) */
    public record RateLimit(Integer perSecond) {

        public RateLimit {
            perSecond = perSecond == null ? 5 : perSecond;
            if (perSecond < 1) {
                throw new IllegalArgumentException("betstream.bets.rate-limit.per-second must be at least 1");
            }
        }
    }

    /**
     * @param ttl           how long the result of an accepted request is replayed (default 24h)
     * @param inProgressTtl how long a request in progress holds its key (default 30s)
     */
    public record Idempotency(Duration ttl, Duration inProgressTtl) {

        public Idempotency {
            ttl = ttl == null ? Duration.ofHours(24) : ttl;
            inProgressTtl = inProgressTtl == null ? Duration.ofSeconds(30) : inProgressTtl;
            if (ttl.toSeconds() < 1 || inProgressTtl.toSeconds() < 1) {
                throw new IllegalArgumentException("betstream.bets.idempotency TTLs must be at least 1 second");
            }
        }
    }
}
