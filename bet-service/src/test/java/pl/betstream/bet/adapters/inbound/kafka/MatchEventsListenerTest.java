package pl.betstream.bet.adapters.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.application.port.in.RecordMatchEvent;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;

class MatchEventsListenerTest {

    private final RecordMatchEvent recordMatchEvent = mock(RecordMatchEvent.class);
    private final MatchEventsListener listener = new MatchEventsListener(recordMatchEvent);

    private static final UUID MATCH = UUID.randomUUID();
    private static final Instant KICKOFF = Instant.parse("2026-12-02T15:00:00Z");

    @Test
    void finishedEventIsRecordedAsSnapshot() {
        MatchEvent event = new MatchEvent(UUID.randomUUID(), MATCH, MatchEventType.FINISHED, "Lions", "Tigers",
                KICKOFF, "2", Instant.parse("2026-12-02T17:00:00Z"));

        listener.onMessage(EventJson.write(event));

        verify(recordMatchEvent).record(event.eventId(),
                new MatchSnapshot(MATCH, "Lions", "Tigers", KICKOFF, MatchStatus.FINISHED, MatchResult.AWAY_WIN));
    }

    @Test
    void createdEventIsRecordedWithoutResult() {
        MatchEvent event = new MatchEvent(UUID.randomUUID(), MATCH, MatchEventType.CREATED, "Lions", "Tigers",
                KICKOFF, null, Instant.parse("2026-12-02T14:30:00Z"));

        listener.onMessage(EventJson.write(event));

        verify(recordMatchEvent).record(event.eventId(),
                new MatchSnapshot(MATCH, "Lions", "Tigers", KICKOFF, MatchStatus.CREATED, null));
    }

    @Test
    void malformedPayloadThrowsSerializationException() {
        assertThatThrownBy(() -> listener.onMessage("{not json"))
                .isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordMatchEvent);
    }

    @Test
    void invalidEventThrowsSerializationException() {
        String finishedWithoutResult = EventJson.write(new MatchEvent(UUID.randomUUID(), MATCH,
                MatchEventType.STARTED, "Lions", "Tigers", KICKOFF, null, KICKOFF)).replace("STARTED", "FINISHED");

        assertThatThrownBy(() -> listener.onMessage(finishedWithoutResult))
                .isInstanceOf(EventSerializationException.class);
        verifyNoInteractions(recordMatchEvent);
    }
}
