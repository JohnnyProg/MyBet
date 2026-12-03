package pl.betstream.bet.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.application.port.in.RecordSettlement;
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

        verify(recordSettlement).settled(event.eventId(), event.betId(), BetOutcome.WON, new BigDecimal("105.00"));
    }

    @Test
    void lostEventSettlesTheBetAsLost() {
        BetSettledEvent event = event(pl.betstream.events.BetOutcome.LOST, "0");

        listener.onMessage(EventJson.write(event));

        verify(recordSettlement).settled(event.eventId(), event.betId(), BetOutcome.LOST, new BigDecimal("0.00"));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordSettlement);
    }
}
