package pl.betstream.settlement.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.settlement.application.port.in.RecordAcceptedBet;
import pl.betstream.settlement.config.KafkaConsumerConfig;
import pl.betstream.settlement.domain.AcceptedBet;

class BetAcceptedListenerTest {

    private final RecordAcceptedBet recordAcceptedBet = mock(RecordAcceptedBet.class);
    private final BetAcceptedListener listener = new BetAcceptedListener(recordAcceptedBet);

    @Test
    void betAcceptedIsMappedToTheProjection() {
        BetAcceptedEvent event = new BetAcceptedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "X", new BigDecimal("50"), new BigDecimal("3.4"),
                Instant.parse("2026-12-03T12:00:00Z"));

        listener.onMessage(EventJson.write(event));

        verify(recordAcceptedBet).accepted(new AcceptedBet(event.betId(), event.userId(), event.matchId(), "X",
                new BigDecimal("50.00"), new BigDecimal("3.40"), event.occurredAt()));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordAcceptedBet);
    }

    // --- Error handler classification ---

    private static final ConsumerRecord<String, String> RECORD =
            new ConsumerRecord<>("bet.accepted", 0, 42L, "key", "not-json");

    @SuppressWarnings("unchecked")
    private final Consumer<String, String> consumer = mock(Consumer.class);
    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final CommonErrorHandler handler = new KafkaConsumerConfig().kafkaErrorHandler();

    private void fail(Exception cause) {
        handler.handleRemaining(new ListenerExecutionFailedException("listener failed", cause),
                List.of(RECORD), consumer, container);
    }

    @Test
    void unreadablePayloadIsSkippedWithoutRetry() {
        fail(new EventSerializationException("cannot read BetAcceptedEvent", null));

        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));
    }

    @Test
    void otherFailuresAreRetried() {
        // The handler seeks back to the record and rethrows to signal "in retry, not yet recovered".
        assertThatThrownBy(() -> fail(new IllegalStateException("database unavailable")))
                .hasMessageContaining("in retry");

        verify(consumer).seek(new TopicPartition("bet.accepted", 0), 42L);
    }
}
