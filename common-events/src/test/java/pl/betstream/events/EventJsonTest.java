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

    private static final String BET_ID = "9a1c3e5f-7b2d-4f60-8c1e-3d5b7f9a1c3e";
    private static final String USER_ID = "2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b";

    private static final String DOCUMENTED_BET_PLACED_JSON = """
            {"eventId":"%s","betId":"%s","userId":"%s","matchId":"%s","selection":"1",\
            "stake":50.00,"odds":2.10,"occurredAt":"2026-12-02T12:00:00Z"}"""
            .formatted(EVENT_ID, BET_ID, USER_ID, MATCH_ID);

    private static final Instant SAGA_OCCURRED = Instant.parse("2026-12-03T12:00:00Z");

    private static final String DOCUMENTED_FUNDS_RESERVED_JSON = """
            {"eventId":"%s","betId":"%s","userId":"%s","amount":30.00,"occurredAt":"2026-12-03T12:00:00Z"}"""
            .formatted(EVENT_ID, BET_ID, USER_ID);

    private static final String DOCUMENTED_FUNDS_REJECTED_JSON = """
            {"eventId":"%s","betId":"%s","userId":"%s","amount":30.00,"reason":"INSUFFICIENT_FUNDS",\
            "occurredAt":"2026-12-03T12:00:00Z"}"""
            .formatted(EVENT_ID, BET_ID, USER_ID);

    private static final String DOCUMENTED_BET_ACCEPTED_JSON = """
            {"eventId":"%s","betId":"%s","userId":"%s","matchId":"%s","selection":"1",\
            "stake":50.00,"odds":2.10,"occurredAt":"2026-12-03T12:00:00Z"}"""
            .formatted(EVENT_ID, BET_ID, USER_ID, MATCH_ID);

    private static final String DOCUMENTED_BET_SETTLED_JSON = """
            {"eventId":"%s","betId":"%s","userId":"%s","matchId":"%s","outcome":"WON",\
            "payout":105.00,"occurredAt":"2026-12-03T12:00:00Z"}"""
            .formatted(EVENT_ID, BET_ID, USER_ID, MATCH_ID);

    private static BetSettledEvent betSettledEvent(BetOutcome outcome, String payout) {
        return new BetSettledEvent(UUID.fromString(EVENT_ID), UUID.fromString(BET_ID), UUID.fromString(USER_ID),
                UUID.fromString(MATCH_ID), outcome, new BigDecimal(payout), SAGA_OCCURRED);
    }

    private static WalletFundsReservedEvent fundsReservedEvent() {
        return new WalletFundsReservedEvent(UUID.fromString(EVENT_ID), UUID.fromString(BET_ID),
                UUID.fromString(USER_ID), new BigDecimal("30"), SAGA_OCCURRED);
    }

    private static WalletFundsRejectedEvent fundsRejectedEvent() {
        return new WalletFundsRejectedEvent(UUID.fromString(EVENT_ID), UUID.fromString(BET_ID),
                UUID.fromString(USER_ID), new BigDecimal("30"), RejectionReasons.INSUFFICIENT_FUNDS, SAGA_OCCURRED);
    }

    private static BetAcceptedEvent betAcceptedEvent() {
        return new BetAcceptedEvent(UUID.fromString(EVENT_ID), UUID.fromString(BET_ID), UUID.fromString(USER_ID),
                UUID.fromString(MATCH_ID), "1", new BigDecimal("50"), new BigDecimal("2.1"), SAGA_OCCURRED);
    }

    private static BetPlacedEvent betPlacedEvent() {
        return new BetPlacedEvent(UUID.fromString(EVENT_ID), UUID.fromString(BET_ID), UUID.fromString(USER_ID),
                UUID.fromString(MATCH_ID), "1", new BigDecimal("50"), new BigDecimal("2.1"), OCCURRED);
    }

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

    @Test
    void betPlacedEventSurvivesRoundTrip() {
        BetPlacedEvent original = betPlacedEvent();

        assertEquals(original, EventJson.read(EventJson.write(original), BetPlacedEvent.class));
    }

    @Test
    void fundsReservedEventSurvivesRoundTrip() {
        WalletFundsReservedEvent original = fundsReservedEvent();

        assertEquals(original, EventJson.read(EventJson.write(original), WalletFundsReservedEvent.class));
    }

    @Test
    void fundsRejectedEventSurvivesRoundTrip() {
        WalletFundsRejectedEvent original = fundsRejectedEvent();

        assertEquals(original, EventJson.read(EventJson.write(original), WalletFundsRejectedEvent.class));
    }

    @Test
    void betAcceptedEventSurvivesRoundTrip() {
        BetAcceptedEvent original = betAcceptedEvent();

        assertEquals(original, EventJson.read(EventJson.write(original), BetAcceptedEvent.class));
    }

    @Test
    void wonBetSettledEventSurvivesRoundTrip() {
        BetSettledEvent original = betSettledEvent(BetOutcome.WON, "51.66");

        assertEquals(original, EventJson.read(EventJson.write(original), BetSettledEvent.class));
    }

    @Test
    void lostBetSettledEventSurvivesRoundTrip() {
        BetSettledEvent original = betSettledEvent(BetOutcome.LOST, "0");

        assertEquals(original, EventJson.read(EventJson.write(original), BetSettledEvent.class));
    }

    // --- Wire format ---

    @Test
    void documentedBetSettledExampleParsesAndIsWrittenIdentically() {
        BetSettledEvent event = EventJson.read(DOCUMENTED_BET_SETTLED_JSON, BetSettledEvent.class);

        assertEquals(UUID.fromString(BET_ID), event.betId());
        assertEquals(UUID.fromString(USER_ID), event.userId());
        assertEquals(UUID.fromString(MATCH_ID), event.matchId());
        assertEquals(BetOutcome.WON, event.outcome());
        assertEquals(new BigDecimal("105.00"), event.payout());
        assertEquals(SAGA_OCCURRED, event.occurredAt());
        assertEquals(DOCUMENTED_BET_SETTLED_JSON, EventJson.write(event));
        assertEquals(DOCUMENTED_BET_SETTLED_JSON, EventJson.write(betSettledEvent(BetOutcome.WON, "105")));
    }

    @Test
    void lostBetSettledEventWritesZeroPayoutAsNumber() {
        String json = EventJson.write(betSettledEvent(BetOutcome.LOST, "0"));

        assertTrue(json.contains("\"outcome\":\"LOST\",\"payout\":0.00,"), json);
    }

    @Test
    void unknownOutcomeFailsNamingOutcome() {
        String json = DOCUMENTED_BET_SETTLED_JSON.replace("\"WON\"", "\"VOID\"");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, BetSettledEvent.class));
        assertTrue(e.getMessage().contains("outcome"), e.getMessage());
    }

    @Test
    void missingOutcomeFailsNamingOutcome() {
        String json = DOCUMENTED_BET_SETTLED_JSON.replace("\"outcome\":\"WON\",", "");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, BetSettledEvent.class));
        assertTrue(e.getMessage().contains("outcome"), e.getMessage());
    }

    @Test
    void payoutInconsistentWithOutcomeFailsNamingPayout() {
        String json = DOCUMENTED_BET_SETTLED_JSON.replace("\"WON\"", "\"LOST\"");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, BetSettledEvent.class));
        assertTrue(e.getMessage().contains("payout"), e.getMessage());
    }

    @Test
    void documentedFundsReservedExampleParsesAndIsWrittenIdentically() {
        WalletFundsReservedEvent event = EventJson.read(DOCUMENTED_FUNDS_RESERVED_JSON, WalletFundsReservedEvent.class);

        assertEquals(UUID.fromString(BET_ID), event.betId());
        assertEquals(UUID.fromString(USER_ID), event.userId());
        assertEquals(new BigDecimal("30.00"), event.amount());
        assertEquals(SAGA_OCCURRED, event.occurredAt());
        assertEquals(DOCUMENTED_FUNDS_RESERVED_JSON, EventJson.write(event));
        assertEquals(DOCUMENTED_FUNDS_RESERVED_JSON, EventJson.write(fundsReservedEvent()));
    }

    @Test
    void documentedFundsRejectedExampleParsesAndIsWrittenIdentically() {
        WalletFundsRejectedEvent event = EventJson.read(DOCUMENTED_FUNDS_REJECTED_JSON, WalletFundsRejectedEvent.class);

        assertEquals(UUID.fromString(BET_ID), event.betId());
        assertEquals(new BigDecimal("30.00"), event.amount());
        assertEquals(RejectionReasons.INSUFFICIENT_FUNDS, event.reason());
        assertEquals(SAGA_OCCURRED, event.occurredAt());
        assertEquals(DOCUMENTED_FUNDS_REJECTED_JSON, EventJson.write(event));
        assertEquals(DOCUMENTED_FUNDS_REJECTED_JSON, EventJson.write(fundsRejectedEvent()));
    }

    @Test
    void documentedBetAcceptedExampleParsesAndIsWrittenIdentically() {
        BetAcceptedEvent event = EventJson.read(DOCUMENTED_BET_ACCEPTED_JSON, BetAcceptedEvent.class);

        assertEquals(UUID.fromString(BET_ID), event.betId());
        assertEquals(UUID.fromString(MATCH_ID), event.matchId());
        assertEquals("1", event.selection());
        assertEquals(new BigDecimal("50.00"), event.stake());
        assertEquals(new BigDecimal("2.10"), event.odds());
        assertEquals(SAGA_OCCURRED, event.occurredAt());
        assertEquals(DOCUMENTED_BET_ACCEPTED_JSON, EventJson.write(event));
        assertEquals(DOCUMENTED_BET_ACCEPTED_JSON, EventJson.write(betAcceptedEvent()));
    }

    @Test
    void unknownRejectionReasonFailsNamingReason() {
        String json = DOCUMENTED_FUNDS_REJECTED_JSON.replace("INSUFFICIENT_FUNDS", "NO_MONEY");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, WalletFundsRejectedEvent.class));
        assertTrue(e.getMessage().contains("reason"), e.getMessage());
    }

    @Test
    void documentedBetPlacedExampleParses() {
        BetPlacedEvent event = EventJson.read(DOCUMENTED_BET_PLACED_JSON, BetPlacedEvent.class);

        assertEquals(UUID.fromString(BET_ID), event.betId());
        assertEquals(UUID.fromString(USER_ID), event.userId());
        assertEquals(UUID.fromString(MATCH_ID), event.matchId());
        assertEquals("1", event.selection());
        assertEquals(new BigDecimal("50.00"), event.stake());
        assertEquals(new BigDecimal("2.10"), event.odds());
        assertEquals(OCCURRED, event.occurredAt());
    }

    @Test
    void betPlacedEventIsWrittenInDocumentedFormat() {
        assertEquals(DOCUMENTED_BET_PLACED_JSON, EventJson.write(betPlacedEvent()));
        assertEquals(DOCUMENTED_BET_PLACED_JSON,
                EventJson.write(EventJson.read(DOCUMENTED_BET_PLACED_JSON, BetPlacedEvent.class)));
    }

    @Test
    void betPlacedTimestampIsIsoString() {
        String json = EventJson.write(betPlacedEvent());

        assertTrue(json.contains("\"occurredAt\":\"2026-12-02T12:00:00Z\""), json);
    }

    @Test
    void invalidBetPlacedStakeFailsNamingTheValue() {
        String json = DOCUMENTED_BET_PLACED_JSON.replace("\"stake\":50.00", "\"stake\":1.005");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, BetPlacedEvent.class));
        assertTrue(e.getMessage().contains("1.005"), e.getMessage());
    }

    @Test
    void betPlacedWithoutBetIdFails() {
        String json = DOCUMENTED_BET_PLACED_JSON.replace("\"betId\":\"%s\",".formatted(BET_ID), "");

        EventSerializationException e = assertThrows(EventSerializationException.class,
                () -> EventJson.read(json, BetPlacedEvent.class));
        assertTrue(e.getMessage().contains("betId"), e.getMessage());
    }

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
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, BetPlacedEvent.class));
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, WalletFundsReservedEvent.class));
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, WalletFundsRejectedEvent.class));
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, BetAcceptedEvent.class));
        assertThrows(EventSerializationException.class, () -> EventJson.read(json, BetSettledEvent.class));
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
