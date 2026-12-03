package pl.betstream.bet.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the live bet status stream {@code GET /bets/stream}, {@code betstream.stream.*}.
 *
 * @param timeout    how long one stream connection stays open; browsers' {@code EventSource}
 *                   reconnects on its own (default 30m)
 * @param heartbeat  interval of keep-alive comments on idle streams (default 15s); read by
 *                   {@code @Scheduled} directly
 * @param queueSize  most events waiting to be sent; on overflow new events are dropped (default 1000)
 */
@ConfigurationProperties("betstream.stream")
public record StreamProperties(Duration timeout, Duration heartbeat, Integer queueSize) {

    public StreamProperties {
        timeout = timeout == null ? Duration.ofMinutes(30) : timeout;
        heartbeat = heartbeat == null ? Duration.ofSeconds(15) : heartbeat;
        queueSize = queueSize == null ? 1000 : queueSize;
        if (timeout.isNegative() || timeout.isZero() || heartbeat.isNegative() || heartbeat.isZero()) {
            throw new IllegalArgumentException("betstream.stream timeout and heartbeat must be positive");
        }
        if (queueSize < 1) {
            throw new IllegalArgumentException("betstream.stream.queue-size must be at least 1");
        }
    }
}
