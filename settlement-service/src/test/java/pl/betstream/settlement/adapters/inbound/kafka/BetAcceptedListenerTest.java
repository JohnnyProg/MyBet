package pl.betstream.settlement.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.settlement.application.port.in.RecordAcceptedBet;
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

        verify(recordAcceptedBet).accepted(event.eventId(), new AcceptedBet(event.betId(), event.userId(), event.matchId(), "X",
                new BigDecimal("50.00"), new BigDecimal("3.40"), event.occurredAt()));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordAcceptedBet);
    }
}
