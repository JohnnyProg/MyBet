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

class BetAcceptedEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant OCCURRED = Instant.parse("2026-12-03T12:00:00Z");

    private static BetAcceptedEvent event(String selection, String stake, String odds) {
        return new BetAcceptedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, selection,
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

    // --- Valid bet accepted event ---

    @Test
    void validEventExposesNormalisedValues() {
        BetAcceptedEvent event = event("X", "50", "3.4");

        assertEquals("X", event.selection());
        assertEquals(new BigDecimal("50.00"), event.stake());
        assertEquals(new BigDecimal("3.40"), event.odds());
        assertEquals(BET_ID, event.betId());
        assertEquals(USER_ID, event.userId());
        assertEquals(MATCH_ID, event.matchId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "X", "2"})
    void everySelectionIsAccepted(String selection) {
        assertEquals(selection, event(selection, "10", "1.50").selection());
    }

    // --- Invalid values ---

    @Test
    void invalidSelectionIsRejectedByName() {
        assertRejected("selection must be one of", () -> event("12", "50", "2.10"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5"})
    void nonPositiveStakeIsRejectedWithValue(String stake) {
        assertRejected("stake must be greater than 0 but was " + stake, () -> event("1", stake, "2.10"));
    }

    @Test
    void stakeWithFractionsOfACentIsRejected() {
        assertRejected("stake must have at most 2 decimal places but was 1.005", () -> event("1", "1.005", "2.10"));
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
                () -> new BetAcceptedEvent(null, BET_ID, USER_ID, MATCH_ID, "1", stake, odds, OCCURRED));
        assertNullRejected("betId",
                () -> new BetAcceptedEvent(EVENT_ID, null, USER_ID, MATCH_ID, "1", stake, odds, OCCURRED));
        assertNullRejected("userId",
                () -> new BetAcceptedEvent(EVENT_ID, BET_ID, null, MATCH_ID, "1", stake, odds, OCCURRED));
        assertNullRejected("matchId",
                () -> new BetAcceptedEvent(EVENT_ID, BET_ID, USER_ID, null, "1", stake, odds, OCCURRED));
        assertNullRejected("selection",
                () -> new BetAcceptedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, null, stake, odds, OCCURRED));
        assertNullRejected("stake",
                () -> new BetAcceptedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, "1", null, odds, OCCURRED));
        assertNullRejected("odds",
                () -> new BetAcceptedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, "1", stake, null, OCCURRED));
        assertNullRejected("occurredAt",
                () -> new BetAcceptedEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, "1", stake, odds, null));
    }

    @Test
    void topicConstantMatchesContract() {
        assertEquals("bet.accepted", Topics.BET_ACCEPTED);
    }
}
