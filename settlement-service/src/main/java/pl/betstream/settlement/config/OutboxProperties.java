package pl.betstream.settlement.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the outbox relay, {@code betstream.outbox.*}.
 *
 * @param enabled      whether the relay runs (default true; tests may switch it off)
 * @param pollInterval pause between two runs (default 500ms); read by {@code @Scheduled} directly
 * @param batchSize    most records published per run (default 100)
 * @param sendTimeout  how long one send may wait for Kafka's acknowledgement (default 5s)
 */
@ConfigurationProperties("betstream.outbox")
public record OutboxProperties(Boolean enabled, Duration pollInterval, Integer batchSize, Duration sendTimeout) {

    public OutboxProperties {
        enabled = enabled == null ? Boolean.TRUE : enabled;
        pollInterval = pollInterval == null ? Duration.ofMillis(500) : pollInterval;
        batchSize = batchSize == null ? 100 : batchSize;
        sendTimeout = sendTimeout == null ? Duration.ofSeconds(5) : sendTimeout;
        if (batchSize < 1) {
            throw new IllegalArgumentException("betstream.outbox.batch-size must be at least 1");
        }
        if (sendTimeout.isNegative() || sendTimeout.isZero()) {
            throw new IllegalArgumentException("betstream.outbox.send-timeout must be positive");
        }
    }
}
