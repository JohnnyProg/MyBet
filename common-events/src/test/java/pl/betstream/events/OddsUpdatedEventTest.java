package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OddsUpdatedEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant OCCURRED = Instant.parse("2026-12-02T12:00:00Z");

    private static Map<String, BigDecimal> odds(String home, String draw, String away) {
        Map<String, BigDecimal> odds = new HashMap<>();
        odds.put("1", new BigDecimal(home));
        odds.put("X", new BigDecimal(draw));
        odds.put("2", new BigDecimal(away));
        return odds;
    }

    private static OddsUpdatedEvent event(Map<String, BigDecimal> odds, long version) {
        return new OddsUpdatedEvent(EVENT_ID, MATCH_ID, Markets.ONE_X_TWO, odds, version, OCCURRED);
    }

    private static void assertRejected(String expectedInMessage, Runnable creation) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, creation::run);
        assertTrue(e.getMessage().contains(expectedInMessage), e.getMessage());
    }

    // --- Odds update event ---

    @Test
    void validOddsUpdateExposesPricesAndVersion() {
        OddsUpdatedEvent event = event(odds("2.10", "3.40", "3.00"), 17);

        assertEquals(new BigDecimal("2.10"), event.odds().get("1"));
        assertEquals(new BigDecimal("3.40"), event.odds().get("X"));
        assertEquals(new BigDecimal("3.00"), event.odds().get("2"));
        assertEquals(17, event.version());
        assertEquals("1X2", event.market());
        assertEquals(List.of("1", "X", "2"), List.copyOf(event.odds().keySet()));
    }

    @Test
    void missingSelectionIsRejectedByName() {
        Map<String, BigDecimal> odds = odds("2.10", "3.40", "3.00");
        odds.remove("X");
        assertRejected("missing selection 'X'", () -> event(odds, 1));
    }

    @Test
    void unknownSelectionIsRejected() {
        Map<String, BigDecimal> odds = odds("2.10", "3.40", "3.00");
        odds.put("12", new BigDecimal("1.20"));
        assertRejected("unknown selection '12'", () -> event(odds, 1));
    }

    @Test
    void nullPriceIsRejected() {
        Map<String, BigDecimal> odds = odds("2.10", "3.40", "3.00");
        odds.put("2", null);
        assertRejected("missing selection '2'", () -> event(odds, 1));
    }

    @Test
    void priceBelowMinimumIsRejectedWithValue() {
        assertRejected("1.00", () -> event(odds("1.00", "3.40", "3.00"), 1));
    }

    @Test
    void minimumPriceIsAccepted() {
        assertEquals(new BigDecimal("1.01"), event(odds("1.01", "3.40", "3.00"), 1).odds().get("1"));
    }

    @Test
    void versionZeroIsRejectedWithValue() {
        assertRejected("version must be at least 1 but was 0", () -> event(odds("2.10", "3.40", "3.00"), 0));
    }

    @Test
    void negativeVersionIsRejected() {
        assertRejected("-3", () -> event(odds("2.10", "3.40", "3.00"), -3));
    }

    @Test
    void otherMarketIsRejected() {
        assertRejected("market", () -> new OddsUpdatedEvent(
                EVENT_ID, MATCH_ID, "OVER_UNDER", odds("2.10", "3.40", "3.00"), 1, OCCURRED));
    }

    @Test
    void nullFieldsAreRejectedWithTheirName() {
        Map<String, BigDecimal> odds = odds("2.10", "3.40", "3.00");
        assertNullRejected("eventId", () -> new OddsUpdatedEvent(null, MATCH_ID, "1X2", odds, 1, OCCURRED));
        assertNullRejected("matchId", () -> new OddsUpdatedEvent(EVENT_ID, null, "1X2", odds, 1, OCCURRED));
        assertNullRejected("market", () -> new OddsUpdatedEvent(EVENT_ID, MATCH_ID, null, odds, 1, OCCURRED));
        assertNullRejected("odds", () -> new OddsUpdatedEvent(EVENT_ID, MATCH_ID, "1X2", null, 1, OCCURRED));
        assertNullRejected("occurredAt", () -> new OddsUpdatedEvent(EVENT_ID, MATCH_ID, "1X2", odds, 1, null));
    }

    private static void assertNullRejected(String field, Runnable creation) {
        NullPointerException e = assertThrows(NullPointerException.class, creation::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }

    @Test
    void pricesAreNormalisedToScaleTwo() {
        OddsUpdatedEvent shortScale = event(odds("2.1", "3.4", "3"), 5);
        OddsUpdatedEvent fullScale = event(odds("2.10", "3.40", "3.00"), 5);

        assertEquals(fullScale, shortScale);
        assertEquals(2, shortScale.odds().get("2").scale());
    }

    // --- Events are immutable ---

    @Test
    void changingSourceMapAfterCreationDoesNotChangeEvent() {
        Map<String, BigDecimal> source = odds("2.10", "3.40", "3.00");
        OddsUpdatedEvent event = event(source, 1);

        source.put("1", new BigDecimal("9.99"));
        source.remove("X");

        assertEquals(new BigDecimal("2.10"), event.odds().get("1"));
        assertEquals(new BigDecimal("3.40"), event.odds().get("X"));
    }

    @Test
    void oddsCannotBeModifiedThroughEvent() {
        OddsUpdatedEvent event = event(odds("2.10", "3.40", "3.00"), 1);

        assertThrows(UnsupportedOperationException.class, () -> event.odds().put("1", BigDecimal.TEN));
        assertThrows(UnsupportedOperationException.class, () -> event.odds().remove("X"));
    }

    @Test
    void constantsMatchContract() {
        assertEquals("match.events", Topics.MATCH_EVENTS);
        assertEquals("odds.updated", Topics.ODDS_UPDATED);
        assertEquals("1X2", Markets.ONE_X_TWO);
        assertEquals(List.of("1", "X", "2"), Selections.ALL);
    }
}
