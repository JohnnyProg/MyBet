package pl.betstream.wallet.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.wallet.application.port.in.ReserveFunds;

class BetPlacedListenerTest {

    private final ReserveFunds reserveFunds = mock(ReserveFunds.class);
    private final BetPlacedListener listener = new BetPlacedListener(reserveFunds);

    @Test
    void betPlacedIsMappedToAReservation() {
        BetPlacedEvent event = new BetPlacedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "1", new BigDecimal("30"), new BigDecimal("2.10"),
                Instant.parse("2026-12-03T12:00:00Z"));

        listener.onMessage(EventJson.write(event));

        verify(reserveFunds).reserve(event.eventId(), event.betId(), event.userId(), new BigDecimal("30.00"));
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
}
