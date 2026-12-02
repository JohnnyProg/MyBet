package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class EventJsonTest {

    private static final String EVENT_ID = "5b0f9c1e-8f0a-4d6c-9a43-2f6f1d1b7e01";
    private static final String MATCH_ID = "0c7d2e5a-3b9f-4c11-8e2d-6a5b4c3d2e1f";
    private static final Instant OCCURRED = Instant.parse("2026-12-02T12:00:00Z");

    private static final String DOCUMENTED_ODDS_JSON = """
            {"eventId":"%s","matchId":"%s","market":"1X2","odds":{"1":2.10,"X":3.40,"2":3.00},\
            "version":17,"occurredAt":"2026-12-02T12:00:00Z"}""".formatted(EVENT_ID, MATCH_ID);

    private static OddsUpdatedEvent oddsEvent() {
        return new OddsUpdatedEvent(UUID.fromString(EVENT_ID), UUID.fromString(MATCH_ID), Markets.ONE_X_TWO,
                Map.of("1", new BigDecimal("2.1"), "X", new BigDecimal("3.40"), "2", new BigDecimal("3")),
                17, OCCURRED);
    }

    private static MatchEvent matchEvent(MatchEventType type, String result) {
        return new MatchEvent(UUID.fromString(EVENT_ID), UUID.fromString(MATCH_ID), type, "Lions", "Tigers",
                Instant.parse("2026-12-02T15:00:00Z"), result, OCCURRED);
    }

    // --- Round trip ---

    @Test
    void oddsEventSurvivesRoundTrip() {
        OddsUpdatedEvent original = oddsEvent();

        assertEquals(original, EventJson.read(EventJson.write(original), OddsUpdatedEvent.class));
    }

    @ParameterizedTest
    @EnumSource(MatchEventType.class)
    void matchEventSurvivesRoundTrip(MatchEventType type) {
        MatchEvent original = matchEvent(type, type == MatchEventType.FINISHED ? "2" : null);

        assertEquals(original, EventJson.read(EventJson.write(original), MatchEvent.class));
    }

    // --- Wire format ---

    @Test
    void documentedExampleParses() {
        OddsUpdatedEvent event = EventJson.read(DOCUMENTED_ODDS_JSON, OddsUpdatedEvent.class);

        assertEquals(17, event.version());
        assertEquals(new BigDecimal("2.10"), event.odds().get("1"));
        assertEquals(UUID.fromString(MATCH_ID), event.matchId());
        assertEquals(OCCURRED, event.occurredAt());
    }

    @Test
    void oddsEventIsWrittenInDocumentedFormat() {
        assertEquals(DOCUMENTED_ODDS_JSON, EventJson.write(oddsEvent()));
    }

    @Test
    void timestampsAreIsoStrings() {
        String json = EventJson.write(matchEvent(MatchEventType.CREATED, null));

        assertTrue(json.contains("\"occurredAt\":\"2026-12-02T12:00:00Z\""), json);
        assertTrue(json.contains("\"kickoffAt\":\"2026-12-02T15:00:00Z\""), json);
    }

    @Test
    void payloadCarriesNoTypeInformation() {
        String json = EventJson.write(matchEvent(MatchEventType.FINISHED, "1"));

        assertFalse(json.contains("pl.betstream"), json);
        assertFalse(json.contains("@class"), json);
        assertFalse(json.contains("@type"), json);
    }

    @Test
    void matchEventWithoutResultWritesNullResult() {
        String json = EventJson.write(matchEvent(MatchEventType.STARTED, null));

        assertTrue(json.contains("\"result\":null"), json);
        assertNull(EventJson.read(json, MatchEvent.class).result());
    }

    // --- Tolerant reader ---

    @Test
    void unknownFieldIsIgnored() {
        String json = DOCUMENTED_ODDS_JSON.replace("{\"eventId\"", "{\"source\":\"simulator\",\"eventId\"");

        OddsUpdatedEvent event = EventJson.read(json, OddsUpdatedEvent.class);

        assertEquals(17, event.version());
        assertEquals(new BigDecimal("3.40"), event.odds().get("X"));
    }

    @Test
    void matchEventWithoutResultFieldParses() {
        String json = """
                {"eventId":"%s","matchId":"%s","type":"CREATED","homeTeam":"Lions","awayTeam":"Tigers",\
                "kickoffAt":"2026-12-02T15:00:00Z","occurredAt":"2026-12-02T12:00:00Z","source":"simulator"}"""
                .formatted(EVENT_ID, MATCH_ID);

        MatchEvent event = EventJson.read(json, MatchEvent.class);

        assertEquals(MatchEventType.CREATED, event.type());
        assertNull(event.result());
    }

    // --- Malformed payload ---

    @ParameterizedTest
    @ValueSource(strings = {
            "not json",
            "",
            "{\"eventId\":",
            "[]",
            "{}"
    })
    void malformedJsonFails(String json) {
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, OddsUpdatedEvent.class));
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, MatchEvent.class));
    }

    @Test
    void nullPayloadFails() {
        assertThrows(EventSerializationException.class, () -> EventJson.read(null, MatchEvent.class));
    }

    @Test
    void trailingGarbageFails() {
        assertThrows(EventSerializationException.class,
                () -> EventJson.read(DOCUMENTED_ODDS_JSON + " {}", OddsUpdatedEvent.class));
    }

    @Test
    void invalidPriceFailsNamingTheValue() {
        String json = DOCUMENTED_ODDS_JSON.replace("\"1\":2.10", "\"1\":1.00");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, OddsUpdatedEvent.class));
        assertTrue(e.getMessage().contains("1.00"), e.getMessage());
    }

    @Test
    void missingSelectionFails() {
        String json = DOCUMENTED_ODDS_JSON.replace("\"X\":3.40,", "");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, OddsUpdatedEvent.class));
        assertTrue(e.getMessage().contains("'X'"), e.getMessage());
    }

    @Test
    void missingVersionFails() {
        String json = DOCUMENTED_ODDS_JSON.replace("\"version\":17,", "");

        assertThrows(EventSerializationException.class, () -> EventJson.read(json, OddsUpdatedEvent.class));
    }

    @Test
    void invalidUuidFails() {
        String json = DOCUMENTED_ODDS_JSON.replace(MATCH_ID, "not-a-uuid");

        assertThrows(EventSerializationException.class, () -> EventJson.read(json, OddsUpdatedEvent.class));
    }

    @Test
    void unparseableTimestampFails() {
        String json = DOCUMENTED_ODDS_JSON.replace("\"2026-12-02T12:00:00Z\"", "\"yesterday\"");

        assertThrows(EventSerializationException.class, () -> EventJson.read(json, OddsUpdatedEvent.class));
    }

    @Test
    void finishedEventWithoutResultFails() {
        String json = EventJson.write(matchEvent(MatchEventType.STARTED, null)).replace("STARTED", "FINISHED");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, MatchEvent.class));
        assertTrue(e.getMessage().contains("result"), e.getMessage());
    }

    @Test
    void unknownEventTypeFails() {
        String json = EventJson.write(matchEvent(MatchEventType.STARTED, null)).replace("STARTED", "PAUSED");

        assertThrows(EventSerializationException.class, () -> EventJson.read(json, MatchEvent.class));
    }
}
