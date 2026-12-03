package pl.betstream.bet.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.application.port.in.UpdateOdds;
import pl.betstream.bet.domain.Odds;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.OddsUpdatedEvent;

class OddsUpdatedListenerTest {

    private final UpdateOdds updateOdds = mock(UpdateOdds.class);
    private final OddsUpdatedListener listener = new OddsUpdatedListener(updateOdds);

    @Test
    void oddsEventIsPassedToUseCase() {
        UUID matchId = UUID.randomUUID();
        Instant occurredAt = Instant.parse("2026-12-02T12:00:00Z");
        OddsUpdatedEvent event = new OddsUpdatedEvent(UUID.randomUUID(), matchId, "1X2",
                Map.of("1", new BigDecimal("2.10"), "X", new BigDecimal("3.40"), "2", new BigDecimal("3.00")),
                17, occurredAt);

        listener.onMessage(EventJson.write(event));

        verify(updateOdds).update(event.eventId(), new Odds(matchId, "1X2", new BigDecimal("2.10"), new BigDecimal("3.40"),
                new BigDecimal("3.00"), 17, occurredAt));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("garbage"))
                .isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(updateOdds);
    }

    @Test
    void invalidPriceThrowsSerializationException() {
        String json = """
                {"eventId":"%s","matchId":"%s","market":"1X2","odds":{"1":1.00,"X":3.40,"2":3.00},\
                "version":1,"occurredAt":"2026-12-02T12:00:00Z"}""".formatted(UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> listener.onMessage(json)).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(updateOdds);
    }
}
