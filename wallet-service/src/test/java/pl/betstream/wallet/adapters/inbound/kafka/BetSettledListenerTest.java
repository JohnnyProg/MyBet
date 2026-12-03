package pl.betstream.wallet.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.wallet.application.port.in.SettleFunds;
import pl.betstream.wallet.application.port.in.SettleFunds.BetResult;

class BetSettledListenerTest {

    private final SettleFunds settleFunds = mock(SettleFunds.class);
    private final BetSettledListener listener = new BetSettledListener(settleFunds);

    private static BetSettledEvent event(BetOutcome outcome, String payout) {
        return new BetSettledEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                outcome, new BigDecimal(payout), Instant.parse("2026-12-03T14:00:00Z"));
    }

    @Test
    void wonBetIsMappedToAPayout() {
        BetSettledEvent event = event(BetOutcome.WON, "63");

        listener.onMessage(EventJson.write(event));

        verify(settleFunds).settle(event.eventId(), event.betId(), event.userId(), BetResult.WON, new BigDecimal("63.00"));
    }

    @Test
    void lostBetIsMappedToALoss() {
        BetSettledEvent event = event(BetOutcome.LOST, "0");

        listener.onMessage(EventJson.write(event));

        verify(settleFunds).settle(event.eventId(), event.betId(), event.userId(), BetResult.LOST, new BigDecimal("0.00"));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(settleFunds);
    }
}
