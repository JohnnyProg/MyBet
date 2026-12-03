package pl.betstream.bet.adapters.inbound.kafka;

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
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.UnknownBetException;
import pl.betstream.bet.application.port.in.RecordSettlement;
import pl.betstream.bet.config.KafkaConsumerConfig;
import pl.betstream.bet.domain.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;

class BetSettledListenerTest {

    private final RecordSettlement recordSettlement = mock(RecordSettlement.class);
    private final BetSettledListener listener = new BetSettledListener(recordSettlement);

    private static BetSettledEvent event(pl.betstream.events.BetOutcome outcome, String payout) {
        return new BetSettledEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                outcome, new BigDecimal(payout), Instant.parse("2026-12-03T14:00:00Z"));
    }

    @Test
    void wonEventSettlesTheBetAsWon() {
        BetSettledEvent event = event(pl.betstream.events.BetOutcome.WON, "105");

        listener.onMessage(EventJson.write(event));

        verify(recordSettlement).settled(event.betId(), BetOutcome.WON, new BigDecimal("105.00"));
    }

    @Test
    void lostEventSettlesTheBetAsLost() {
        BetSettledEvent event = event(pl.betstream.events.BetOutcome.LOST, "0");

        listener.onMessage(EventJson.write(event));

        verify(recordSettlement).settled(event.betId(), BetOutcome.LOST, new BigDecimal("0.00"));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordSettlement);
    }

    // --- Error handler classification ---

    private static final ConsumerRecord<String, String> RECORD =
            new ConsumerRecord<>("bet.settled", 1, 7L, "key", "payload");

    @SuppressWarnings("unchecked")
    private final Consumer<String, String> consumer = mock(Consumer.class);
    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final CommonErrorHandler handler = new KafkaConsumerConfig().kafkaErrorHandler();

    private void fail(Exception cause) {
        handler.handleRemaining(new ListenerExecutionFailedException("listener failed", cause),
                List.of(RECORD), consumer, container);
    }

    @Test
    void unknownBetIsSkippedWithoutRetry() {
        fail(new UnknownBetException(UUID.randomUUID()));

        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));
    }

    @Test
    void unreadablePayloadIsSkippedWithoutRetry() {
        fail(new EventSerializationException("cannot read BetSettledEvent", null));

        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));
    }

    @Test
    void leaderboardOutageIsRetried() {
        assertThatThrownBy(() -> fail(new ServiceUnavailableException("Redis down",
                new RedisConnectionFailureException("down"))))
                .hasMessageContaining("in retry");

        verify(consumer).seek(new TopicPartition("bet.settled", 1), 7L);
    }
}
