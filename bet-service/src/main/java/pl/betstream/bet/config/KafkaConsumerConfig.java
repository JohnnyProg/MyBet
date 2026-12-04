package pl.betstream.bet.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.lang.Nullable;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.Topics;
import pl.betstream.bet.application.UnknownBetException;

/**
 * Error handling for all listeners ({@code match.events}, {@code odds.updated}, {@code wallet.funds-*},
 * {@code bet.settled}; Stage 6 design D5): a
 * failing record is retried with exponentially growing pauses ({@link ConsumerRetryProperties}), then
 * published to {@code <topic>.DLT} with Spring's {@code kafka_dlt-*} headers (original topic, partition,
 * offset, consumer group, exception) and skipped, so it never blocks the partition. Unreadable or invalid
 * payloads, and wallet outcomes or settlements of bets bet-service does not know, go to the dead-letter topic at once, as
 * retrying cannot fix them. If publishing to the dead-letter topic fails, the record is retried again.
 */
@Configuration
@EnableConfigurationProperties(ConsumerRetryProperties.class)
public class KafkaConsumerConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConsumerConfig.class);

    static final String DEAD_LETTER_SUFFIX = ".DLT";

    /** Counter of records published to a dead-letter topic, tagged with the original {@code topic} (Stage 7). */
    static final String DLT_PUBLISHED = "betstream.kafka.dlt.published";

    /** The topics this service consumes: their dead-letter counters exist (at 0) from startup. */
    static final List<String> CONSUMED_TOPICS = List.of(Topics.MATCH_EVENTS, Topics.ODDS_UPDATED, Topics.WALLET_FUNDS_RESERVED, Topics.WALLET_FUNDS_REJECTED, Topics.BET_SETTLED);

    /** The dead-letter topic of {@code topic}. */
    public static String deadLetterTopic(String topic) {
        return topic + DEAD_LETTER_SUFFIX;
    }

    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafka, ConsumerRetryProperties retry,
            MeterRegistry registry) {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(retry.maxRetries());
        backOff.setInitialInterval(retry.initialInterval().toMillis());
        backOff.setMultiplier(retry.multiplier());
        backOff.setMaxInterval(retry.maxInterval().toMillis());
        DefaultErrorHandler handler =
                new DefaultErrorHandler(new LoggingDeadLetterRecoverer(kafka, registry), backOff);
        handler.addNotRetryableExceptions(EventSerializationException.class, IllegalArgumentException.class,
                UnknownBetException.class);
        return handler;
    }

    /** Publishes to {@code <topic>.DLT}; a negative partition lets the producer partition by the original key. */
    static final class LoggingDeadLetterRecoverer extends DeadLetterPublishingRecoverer {

        private final MeterRegistry registry;

        LoggingDeadLetterRecoverer(KafkaOperations<?, ?> kafka, MeterRegistry registry) {
            super(kafka, (record, exception) -> new TopicPartition(deadLetterTopic(record.topic()), -1));
            this.registry = registry;
            CONSUMED_TOPICS.forEach(this::deadLettered);
        }

        private Counter deadLettered(String topic) {
            return Counter.builder(DLT_PUBLISHED).description("Records published to <topic>.DLT")
                    .tag("topic", topic).register(registry);
        }

        @Override
        public void accept(ConsumerRecord<?, ?> record, @Nullable Consumer<?, ?> consumer, Exception exception) {
            log.error("Dead-lettering record {}-{}@{} (key {}) to {}: {}", record.topic(), record.partition(),
                    record.offset(), record.key(), deadLetterTopic(record.topic()), rootCause(exception).toString());
            super.accept(record, consumer, exception);
            // Reached only once the dead-letter topic acknowledged the record (a failed send throws above).
            deadLettered(record.topic()).increment();
        }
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
