package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class BetSettledEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant OCCURRED = Instant.parse("2026-12-03T12:00:00Z");

    private static BetSettledEvent event(BetOutcome outcome, String payout) {
        return new BetSettledEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, outcome, new BigDecimal(payout), OCCURRED);
    }

    private static void assertRejected(String expectedInMessage, Runnable creation) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, creation::run);
        assertTrue(e.getMessage().contains(expectedInMessage), e.getMessage());
    }

    private static void assertNullRejected(String field, Runnable creation) {
        NullPointerException e = assertThrows(NullPointerException.class, creation::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }

    // --- Valid events ---

    @Test
    void validWonEventExposesNormalisedPayout() {
        BetSettledEvent event = event(BetOutcome.WON, "105");

        assertEquals(BetOutcome.WON, event.outcome());
        assertEquals(new BigDecimal("105.00"), event.payout());
        assertEquals(BET_ID, event.betId());
        assertEquals(USER_ID, event.userId());
        assertEquals(MATCH_ID, event.matchId());
        assertEquals(OCCURRED, event.occurredAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.0", "0.00"})
    void validLostEventHasZeroPayoutAtScaleTwo(String payout) {
        BetSettledEvent event = event(BetOutcome.LOST, payout);

        assertEquals(BetOutcome.LOST, event.outcome());
        assertEquals(new BigDecimal("0.00"), event.payout());
    }

    @Test
    void smallestWinIsOneCent() {
        assertEquals(new BigDecimal("0.01"), event(BetOutcome.WON, "0.01").payout());
    }

    // --- Payout inconsistent with outcome ---

    @Test
    void wonWithZeroPayoutIsRejectedNamingPayout() {
        assertRejected("payout must be greater than 0 for a WON bet", () -> event(BetOutcome.WON, "0"));
    }

    @Test
    void lostWithPositivePayoutIsRejectedNamingPayout() {
        assertRejected("payout must be 0 for a LOST bet but was 10.00", () -> event(BetOutcome.LOST, "10"));
    }

    // --- Invalid payout ---

    @ParameterizedTest
    @CsvSource({"WON", "LOST"})
    void negativePayoutIsRejectedWithValue(BetOutcome outcome) {
        assertRejected("payout must not be negative but was -1", () -> event(outcome, "-1"));
    }

    @Test
    void payoutWithFractionsOfACentIsRejected() {
        assertRejected("payout must have at most 2 decimal places but was 1.005", () -> event(BetOutcome.WON, "1.005"));
    }

    // --- Missing fields ---

    @Test
    void nullFieldsAreRejectedWithTheirName() {
        BigDecimal payout = BigDecimal.TEN;
        BetOutcome won = BetOutcome.WON;
        assertNullRejected("eventId",
                () -> new BetSettledEvent(null, BET_ID, USER_ID, MATCH_ID, won, payout, OCCURRED));
        assertNullRejected("betId",
                () -> new BetSettledEvent(EVENT_ID, null, USER_ID, MATCH_ID, won, payout, OCCURRED));
        assertNullRejected("userId",
                () -> new BetSettledEvent(EVENT_ID, BET_ID, null, MATCH_ID, won, payout, OCCURRED));
        assertNullRejected("matchId",
                () -> new BetSettledEvent(EVENT_ID, BET_ID, USER_ID, null, won, payout, OCCURRED));
        assertNullRejected("outcome",
                () -> new BetSettledEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, null, payout, OCCURRED));
        assertNullRejected("payout",
                () -> new BetSettledEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, won, null, OCCURRED));
        assertNullRejected("occurredAt",
                () -> new BetSettledEvent(EVENT_ID, BET_ID, USER_ID, MATCH_ID, won, payout, null));
    }

    @Test
    void topicConstantMatchesContract() {
        assertEquals("bet.settled", Topics.BET_SETTLED);
    }
}
