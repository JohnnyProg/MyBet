package pl.betstream.settlement.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.settlement.application.port.in.SettleMatch;

class MatchEventsListenerTest {

    private static final UUID MATCH = UUID.randomUUID();

    private final SettleMatch settleMatch = mock(SettleMatch.class);
    private final MatchEventsListener listener = new MatchEventsListener(settleMatch);

    private static String event(MatchEventType type, String result) {
        return EventJson.write(new MatchEvent(UUID.randomUUID(), MATCH, type, "Lions", "Tigers",
                Instant.parse("2026-12-03T15:00:00Z"), result, Instant.parse("2026-12-03T17:00:00Z")));
    }

    @Test
    void finishedEventSettlesTheMatchWithItsResult() {
        String payload = event(MatchEventType.FINISHED, "X");
        listener.onMessage(payload);

        verify(settleMatch).finished(EventJson.read(payload, MatchEvent.class).eventId(), MATCH, "X");
    }

    @ParameterizedTest
    @EnumSource(value = MatchEventType.class, names = {"CREATED", "STARTED"})
    void otherEventsAreIgnored(MatchEventType type) {
        listener.onMessage(event(type, null));

        verifyNoInteractions(settleMatch);
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("not-json")).isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(settleMatch);
    }
}
