package pl.betstream.bet.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import pl.betstream.events.EventSerializationException;
import pl.betstream.bet.application.UnknownBetException;

/** Classification of failures by the consumers' error handler: retry, or dead-letter topic (Stage 6 D5). */
class KafkaConsumerConfigTest {

    private static final ConsumerRecord<String, String> RECORD =
            new ConsumerRecord<>("wallet.funds-reserved", 1, 7L, "bet-key", "payload");

    @SuppressWarnings("unchecked")
    private final KafkaOperations<Object, Object> kafka = mock(KafkaOperations.class);
    @SuppressWarnings("unchecked")
    private final Consumer<String, String> consumer = mock(Consumer.class);
    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final CommonErrorHandler handler = new KafkaConsumerConfig().kafkaErrorHandler(kafka,
            new ConsumerRetryProperties(2, Duration.ofMillis(1), 2.0, Duration.ofMillis(2)), registry);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void kafkaAcceptsSends() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
    }

    private void fail(Exception cause) {
        handler.handleRemaining(new ListenerExecutionFailedException("listener failed", cause),
                List.of(RECORD), consumer, container);
    }

    @SuppressWarnings("unchecked")
    private ProducerRecord<Object, Object> deadLettered() {
        ArgumentCaptor<ProducerRecord<Object, Object>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(sent.capture());
        return sent.getValue();
    }

    @Test
    void unreadablePayloadIsDeadLetteredAtOnceWithKeyPayloadAndHeaders() {
        fail(new EventSerializationException("cannot read WalletFundsReservedEvent", null));

        ProducerRecord<Object, Object> record = deadLettered();
        assertThat(record.topic()).isEqualTo("wallet.funds-reserved.DLT");
        assertThat(record.partition()).isNull();
        assertThat(record.key()).isEqualTo("bet-key");
        assertThat(record.value()).isEqualTo("payload");
        assertThat(record.headers().lastHeader("kafka_dlt-original-topic").value()).asString().isEqualTo("wallet.funds-reserved");
        assertThat(record.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));
    }

    @Test
    void unknownBetIsDeadLetteredAtOnce() {
        fail(new UnknownBetException(UUID.randomUUID()));

        assertThat(deadLettered().topic()).isEqualTo("wallet.funds-reserved.DLT");
    }

    @Test
    void transientFailureIsRetriedFirst() {
        // The handler seeks back to the record and rethrows to signal "in retry, not yet recovered".
        assertThatThrownBy(() -> fail(new IllegalStateException("leaderboard down")))
                .hasMessageContaining("in retry");

        verify(consumer).seek(new TopicPartition("wallet.funds-reserved", 1), 7L);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void transientFailureIsDeadLetteredAfterTheConfiguredRetries() {
        IllegalStateException failure = new IllegalStateException("database down");
        for (int attempt = 1; attempt <= 2; attempt++) {
            assertThatThrownBy(() -> fail(failure)).hasMessageContaining("in retry");
        }
        verify(kafka, never()).send(any(ProducerRecord.class));

        fail(failure);

        assertThat(deadLettered().topic()).isEqualTo("wallet.funds-reserved.DLT");
    }

    @Test
    void deadLetterTopicName() {
        assertThat(KafkaConsumerConfig.deadLetterTopic("bet.settled")).isEqualTo("bet.settled.DLT");
    }

    @Test
    void invalidRetrySettingsAreRefused() {
        assertThatThrownBy(() -> new ConsumerRetryProperties(-1, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // --- Dead-letter metric (Stage 7, service-metrics "Dead-lettered messages counted") ---

    private double deadLetteredCount(String topic) {
        return registry.get(KafkaConsumerConfig.DLT_PUBLISHED).tag("topic", topic).counter().count();
    }

    @Test
    void deadLetterCountersOfConsumedTopicsStartAtZero() {
        for (String topic : List.of("match.events", "odds.updated", "wallet.funds-reserved", "wallet.funds-rejected", "bet.settled")) {
            assertThat(deadLetteredCount(topic)).isZero();
        }
    }

    @Test
    void publishedDeadLetterIsCountedForItsOriginalTopic() {
        fail(new EventSerializationException("unreadable", null));

        assertThat(deadLetteredCount("wallet.funds-reserved")).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedDeadLetterPublishIsNotCounted() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        assertThatThrownBy(() -> fail(new EventSerializationException("unreadable", null)));

        assertThat(deadLetteredCount("wallet.funds-reserved")).isZero();
    }
}
