package pl.betstream.bet.config;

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

    /** The dead-letter topic of {@code topic}. */
    public static String deadLetterTopic(String topic) {
        return topic + DEAD_LETTER_SUFFIX;
    }

    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafka, ConsumerRetryProperties retry) {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(retry.maxRetries());
        backOff.setInitialInterval(retry.initialInterval().toMillis());
        backOff.setMultiplier(retry.multiplier());
        backOff.setMaxInterval(retry.maxInterval().toMillis());
        DefaultErrorHandler handler = new DefaultErrorHandler(new LoggingDeadLetterRecoverer(kafka), backOff);
        handler.addNotRetryableExceptions(EventSerializationException.class, IllegalArgumentException.class,
                UnknownBetException.class);
        return handler;
    }

    /** Publishes to {@code <topic>.DLT}; a negative partition lets the producer partition by the original key. */
    static final class LoggingDeadLetterRecoverer extends DeadLetterPublishingRecoverer {

        LoggingDeadLetterRecoverer(KafkaOperations<?, ?> kafka) {
            super(kafka, (record, exception) -> new TopicPartition(deadLetterTopic(record.topic()), -1));
        }

        @Override
        public void accept(ConsumerRecord<?, ?> record, @Nullable Consumer<?, ?> consumer, Exception exception) {
            log.error("Dead-lettering record {}-{}@{} (key {}) to {}: {}", record.topic(), record.partition(),
                    record.offset(), record.key(), deadLetterTopic(record.topic()), rootCause(exception).toString());
            super.accept(record, consumer, exception);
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
