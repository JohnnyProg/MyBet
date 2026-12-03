package pl.betstream.bet.adapters.inbound.kafka;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import pl.betstream.bet.application.UnknownBetException;
import pl.betstream.bet.application.port.in.RecordFundsOutcome;
import pl.betstream.bet.config.KafkaConsumerConfig;
import pl.betstream.bet.domain.RejectionReason;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;

class FundsOutcomeListenerTest {

    private static final UUID BET = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    private final RecordFundsOutcome recordFundsOutcome = mock(RecordFundsOutcome.class);
    private final FundsOutcomeListener listener = new FundsOutcomeListener(recordFundsOutcome);

    @Test
    void fundsReservedAcceptsTheBet() {
        listener.onFundsReserved(EventJson.write(
                new WalletFundsReservedEvent(UUID.randomUUID(), BET, UUID.randomUUID(), BigDecimal.TEN, NOW)));

        verify(recordFundsOutcome).fundsReserved(BET);
    }

    @ParameterizedTest
    @EnumSource(RejectionReason.class)
    void fundsRejectedRejectsTheBetWithTheMappedReason(RejectionReason reason) {
        listener.onFundsRejected(EventJson.write(new WalletFundsRejectedEvent(UUID.randomUUID(), BET,
                UUID.randomUUID(), BigDecimal.TEN, reason.name(), NOW)));

        verify(recordFundsOutcome).fundsRejected(BET, reason);
    }

    @Test
    void malformedPayloadsThrowSerializationException() {
        assertThatThrownBy(() -> listener.onFundsReserved("not-json")).isInstanceOf(EventSerializationException.class);
        assertThatThrownBy(() -> listener.onFundsRejected("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordFundsOutcome);
    }

    @Test
    void unknownReasonViolatesTheContract() {
        String json = EventJson.write(new WalletFundsRejectedEvent(UUID.randomUUID(), BET, UUID.randomUUID(),
                BigDecimal.TEN, "INSUFFICIENT_FUNDS", NOW)).replace("INSUFFICIENT_FUNDS", "NO_MONEY");

        assertThatThrownBy(() -> listener.onFundsRejected(json)).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordFundsOutcome);
    }

    @Test
    void everyContractReasonIsMapped() {
        assertThat(FundsOutcomeListener.reason("INSUFFICIENT_FUNDS")).isEqualTo(RejectionReason.INSUFFICIENT_FUNDS);
        assertThat(FundsOutcomeListener.reason("WALLET_NOT_FOUND")).isEqualTo(RejectionReason.WALLET_NOT_FOUND);
        assertThatThrownBy(() -> FundsOutcomeListener.reason("NO_MONEY")).isInstanceOf(IllegalArgumentException.class);
    }

    // --- Error handler: unknown bets are skipped, not retried ---

    private static final ConsumerRecord<String, String> RECORD =
            new ConsumerRecord<>("wallet.funds-reserved", 1, 7L, BET.toString(), "{}");

    @SuppressWarnings("unchecked")
    private final Consumer<String, String> consumer = mock(Consumer.class);
    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final CommonErrorHandler handler = new KafkaConsumerConfig().kafkaErrorHandler();

    @Test
    void unknownBetIsSkippedWithoutRetry() {
        handler.handleRemaining(new ListenerExecutionFailedException("listener failed", new UnknownBetException(BET)),
                List.of(RECORD), consumer, container);

        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));
    }

    @Test
    void otherFailuresAreRetried() {
        assertThatThrownBy(() -> handler.handleRemaining(
                new ListenerExecutionFailedException("listener failed", new IllegalStateException("db down")),
                List.of(RECORD), consumer, container)).hasMessageContaining("in retry");

        verify(consumer).seek(new TopicPartition("wallet.funds-reserved", 1), 7L);
    }
}
