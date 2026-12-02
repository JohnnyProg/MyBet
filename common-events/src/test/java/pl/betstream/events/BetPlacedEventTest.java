package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BetPlacedEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant OCCURRED = Instant.parse("2026-12-02T12:00:00Z");

    private static BetPlacedEvent event(String selection, String stake, String odds) {
        return new BetPlacedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, selection,
                new BigDecimal(stake), new BigDecimal(odds), OCCURRED);
    }

    private static void assertRejected(String expectedInMessage, Runnable creation) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, creation::run);
        assertTrue(e.getMessage().contains(expectedInMessage), e.getMessage());
    }

    private static void assertNullRejected(String field, Runnable creation) {
        NullPointerException e = assertThrows(NullPointerException.class, creation::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }

    // --- Valid bet placed event ---

    @Test
    void validEventExposesNormalisedValues() {
        BetPlacedEvent event = event("1", "50", "2.1");

        assertEquals("1", event.selection());
        assertEquals(new BigDecimal("50.00"), event.stake());
        assertEquals(new BigDecimal("2.10"), event.odds());
        assertEquals(BET_ID, event.betId());
        assertEquals(USER_ID, event.userId());
        assertEquals(MATCH_ID, event.matchId());
    }

    @Test
    void equalAmountsWrittenDifferentlyMakeEqualEvents() {
        assertEquals(event("X", "50.00", "2.10"), event("X", "50", "2.1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "X", "2"})
    void everySelectionIsAccepted(String selection) {
        assertEquals(selection, event(selection, "10", "1.50").selection());
    }

    @Test
    void smallestValuesAreAccepted() {
        BetPlacedEvent event = event("2", "0.01", "1.01");

        assertEquals(new BigDecimal("0.01"), event.stake());
        assertEquals(new BigDecimal("1.01"), event.odds());
    }

    @Test
    void trailingZerosBeyondScaleAreAccepted() {
        assertEquals(new BigDecimal("10.50"), event("1", "10.5000", "2.10").stake());
    }

    // --- Invalid selection ---

    @ParameterizedTest
    @ValueSource(strings = {"12", "3", "x", ""})
    void invalidSelectionIsRejectedByName(String selection) {
        assertRejected("selection", () -> event(selection, "50", "2.10"));
    }

    // --- Invalid stake or odds ---

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-5"})
    void nonPositiveStakeIsRejectedWithValue(String stake) {
        assertRejected("stake must be greater than 0 but was " + stake, () -> event("1", stake, "2.10"));
    }

    @Test
    void stakeWithFractionsOfACentIsRejected() {
        assertRejected("1.005", () -> event("1", "1.005", "2.10"));
    }

    @Test
    void oddsBelowMinimumAreRejectedWithValue() {
        assertRejected("odds must be at least 1.01 but was 1.00", () -> event("1", "50", "1.00"));
    }

    // --- Missing fields ---

    @Test
    void nullFieldsAreRejectedWithTheirName() {
        BigDecimal stake = BigDecimal.TEN;
        BigDecimal odds = new BigDecimal("2.10");
        assertNullRejected("eventId",
                () -> new BetPlacedEvent(null, BET_ID, USER_ID, MATCH_ID, "1", stake, odds, OCCURRED));
        assertNullRejected("betId",
                () -> new BetPlacedEvent(EVENT_ID, null, USER_ID, MATCH_ID, "1", stake, odds, OCCURRED));
        assertNullRejected("userId",
                () -> new BetPlacedEvent(EVENT_ID, BET_ID, null, MATCH_ID, "1", stake, odds, OCCURRED));
        assertNullRejected("matchId",
                () -> new BetPlacedEvent(EVENT_ID, BET_ID, USER_ID, null, "1", stake, odds, OCCURRED));
        assertNullRejected("selection",
                () -> new BetPlacedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, null, stake, odds, OCCURRED));
        assertNullRejected("stake",
                () -> new BetPlacedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, "1", null, odds, OCCURRED));
        assertNullRejected("odds",
                () -> new BetPlacedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, "1", stake, null, OCCURRED));
        assertNullRejected("occurredAt",
                () -> new BetPlacedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, "1", stake, odds, null));
    }

    @Test
    void topicConstantMatchesContract() {
        assertEquals("bet.placed", Topics.BET_PLACED);
    }
}
