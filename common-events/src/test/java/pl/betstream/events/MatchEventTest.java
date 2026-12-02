package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class MatchEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant KICKOFF = Instant.parse("2026-12-02T15:00:00Z");
    private static final Instant OCCURRED = Instant.parse("2026-12-02T12:00:00Z");

    private static MatchEvent event(MatchEventType type, String result) {
        return new MatchEvent(EVENT_ID, MATCH_ID, type, "Lions", "Tigers", KICKOFF, result, OCCURRED);
    }

    @Test
    void finishedEventCarriesResultWithMatchSnapshot() {
        MatchEvent event = event(MatchEventType.FINISHED, "X");

        assertEquals("X", event.result());
        assertEquals("Lions", event.homeTeam());
        assertEquals("Tigers", event.awayTeam());
        assertEquals(KICKOFF, event.kickoffAt());
        assertEquals(MATCH_ID, event.matchId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "X", "2"})
    void finishedEventAcceptsEveryResult(String result) {
        assertEquals(result, event(MatchEventType.FINISHED, result).result());
    }

    @ParameterizedTest
    @EnumSource(value = MatchEventType.class, names = {"CREATED", "STARTED"})
    void nonFinishedEventHasNoResult(MatchEventType type) {
        assertNull(event(type, null).result());
    }

    @Test
    void finishedEventWithoutResultIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> event(MatchEventType.FINISHED, null));
        assertTrue(e.getMessage().contains("result"), e.getMessage());
    }

    @Test
    void resultOnNonFinishedEventIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> event(MatchEventType.STARTED, "1"));
        assertTrue(e.getMessage().contains("only finished matches have a result"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "x", "3", "", "HOME"})
    void unknownResultIsRejected(String result) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> event(MatchEventType.FINISHED, result));
        assertTrue(e.getMessage().contains("result"), e.getMessage());
    }

    @Test
    void nullFieldsAreRejectedWithTheirName() {
        assertNullRejected("eventId",
                () -> new MatchEvent(null, MATCH_ID, MatchEventType.CREATED, "A", "B", KICKOFF, null, OCCURRED));
        assertNullRejected("matchId",
                () -> new MatchEvent(EVENT_ID, null, MatchEventType.CREATED, "A", "B", KICKOFF, null, OCCURRED));
        assertNullRejected("type",
                () -> new MatchEvent(EVENT_ID, MATCH_ID, null, "A", "B", KICKOFF, null, OCCURRED));
        assertNullRejected("homeTeam",
                () -> new MatchEvent(EVENT_ID, MATCH_ID, MatchEventType.CREATED, null, "B", KICKOFF, null, OCCURRED));
        assertNullRejected("awayTeam",
                () -> new MatchEvent(EVENT_ID, MATCH_ID, MatchEventType.CREATED, "A", null, KICKOFF, null, OCCURRED));
        assertNullRejected("kickoffAt",
                () -> new MatchEvent(EVENT_ID, MATCH_ID, MatchEventType.CREATED, "A", "B", null, null, OCCURRED));
        assertNullRejected("occurredAt",
                () -> new MatchEvent(EVENT_ID, MATCH_ID, MatchEventType.CREATED, "A", "B", KICKOFF, null, null));
    }

    private static void assertNullRejected(String field, Runnable creation) {
        NullPointerException e = assertThrows(NullPointerException.class, creation::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }
}
