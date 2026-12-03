package pl.betstream.wallet.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import pl.betstream.events.EventSerializationException;
import pl.betstream.wallet.application.NoReservationException;

/**
 * Error handling for the {@code bet.placed} and {@code bet.settled} listeners, the same as bet-service's (Stage 4 design
 * D6): a failing record is retried twice, one second apart, then logged with topic, partition and
 * offset and skipped, so it never blocks the partition. Unreadable or invalid payloads, and
 * settlements of bets without a reservation, are skipped at once, as retrying cannot fix them.
 * Stage 6 replaces "log and skip" with a dead-letter topic.
 */
@Configuration
public class KafkaConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConsumerConfig.class);

    static final long RETRY_INTERVAL_MS = 1_000;
    static final long MAX_RETRIES = 2;

    @Bean
    public CommonErrorHandler kafkaErrorHandler() {
        DefaultErrorHandler handler = new DefaultErrorHandler(
                (record, exception) -> log.error("Skipping record {}-{}@{} (key {}): {}", record.topic(),
                        record.partition(), record.offset(), record.key(), rootCause(exception).toString()),
                new FixedBackOff(RETRY_INTERVAL_MS, MAX_RETRIES));
        handler.addNotRetryableExceptions(EventSerializationException.class, IllegalArgumentException.class,
                NoReservationException.class);
        return handler;
    }

    private static Throwable rootCause(Throwable exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getCause() != cause) {
            if (cause instanceof EventSerializationException) {
                return cause;
            }
            cause = cause.getCause();
        }
        return cause;
    }
}
