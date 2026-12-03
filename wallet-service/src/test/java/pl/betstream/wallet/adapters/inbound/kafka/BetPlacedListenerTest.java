package pl.betstream.wallet.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThat;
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
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.wallet.application.port.in.ReserveFunds;
import pl.betstream.wallet.config.KafkaConsumerConfig;

class BetPlacedListenerTest {

    private final ReserveFunds reserveFunds = mock(ReserveFunds.class);
    private final BetPlacedListener listener = new BetPlacedListener(reserveFunds);

    @Test
    void betPlacedIsMappedToAReservation() {
        BetPlacedEvent event = new BetPlacedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "1", new BigDecimal("30"), new BigDecimal("2.10"),
                Instant.parse("2026-12-03T12:00:00Z"));

        listener.onMessage(EventJson.write(event));

        verify(reserveFunds).reserve(event.betId(), event.userId(), new BigDecimal("30.00"));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json"))
                .isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(reserveFunds);
    }

    @Test
    void contractViolationThrowsSerializationException() {
        String json = """
                {"eventId":"%s","betId":"%s","userId":"%s","matchId":"%s","selection":"1",\
                "stake":1.005,"odds":2.10,"occurredAt":"2026-12-03T12:00:00Z"}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> listener.onMessage(json)).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(reserveFunds);
    }

    // --- Error handler classification ---

    private static final ConsumerRecord<String, String> RECORD =
            new ConsumerRecord<>("bet.placed", 0, 42L, "key", "not-json");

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
        fail(new EventSerializationException("cannot read BetPlacedEvent", null));

        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));
    }

    @Test
    void otherFailuresAreRetried() {
        // The handler seeks back to the record and rethrows to signal "in retry, not yet recovered".
        assertThatThrownBy(() -> fail(new IllegalStateException("optimistic lock conflict")))
                .hasMessageContaining("in retry");

        verify(consumer).seek(new TopicPartition("bet.placed", 0), 42L);
        assertThat(handler.seeksAfterHandling()).isTrue();
    }
}
