package pl.betstream.settlement.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How a failing Kafka record is retried before it goes to its dead-letter topic,
 * {@code betstream.kafka.consumer.retry.*}: exponentially growing pauses, a bounded number of times.
 *
 * @param maxRetries      retries after the first attempt (default 3)
 * @param initialInterval pause before the first retry (default 500ms)
 * @param multiplier      growth of the pause per retry (default 2.0)
 * @param maxInterval     longest pause (default 5s)
 */
@ConfigurationProperties("betstream.kafka.consumer.retry")
public record ConsumerRetryProperties(Integer maxRetries, Duration initialInterval, Double multiplier,
        Duration maxInterval) {

    public ConsumerRetryProperties {
        maxRetries = maxRetries == null ? 3 : maxRetries;
        initialInterval = initialInterval == null ? Duration.ofMillis(500) : initialInterval;
        multiplier = multiplier == null ? 2.0 : multiplier;
        maxInterval = maxInterval == null ? Duration.ofSeconds(5) : maxInterval;
        if (maxRetries < 0 || multiplier < 1.0 || initialInterval.isNegative()
                || maxInterval.compareTo(initialInterval) < 0) {
            throw new IllegalArgumentException("invalid betstream.kafka.consumer.retry settings");
        }
    }

    /** The defaults. */
    public static ConsumerRetryProperties defaults() {
        return new ConsumerRetryProperties(null, null, null, null);
    }
}
