package pl.betstream.settlement.domain;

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

class AcceptedBetTest {

    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant ACCEPTED = Instant.parse("2026-12-03T12:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-03T14:00:00Z");

    private static AcceptedBet bet(String selection, String stake, String odds) {
        return new AcceptedBet(BET_ID, USER_ID, MATCH_ID, selection, new BigDecimal(stake), new BigDecimal(odds),
                ACCEPTED);
    }

    private static void assertRejected(String expectedInMessage, Runnable action) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, action::run);
        assertTrue(e.getMessage().contains(expectedInMessage), e.getMessage());
    }

    // --- Payout calculation (spec bet-settlement "Payout calculation") ---

    @Test
    void exactProduct() {
        assertEquals(new BigDecimal("105.00"), bet("1", "50.00", "2.10").payout());
    }

    @Test
    void fractionsOfACentAreTruncated() {
        assertEquals(new BigDecimal("51.66"), bet("1", "33.33", "1.55").payout()); // exact 51.6615
    }

    @Test
    void truncationNeverRoundsUp() {
        assertEquals(new BigDecimal("0.99"), bet("1", "0.99", "1.01").payout()); // exact 0.9999
    }

    @Test
    void largeAmountsKeepPrecision() {
        assertEquals(new BigDecimal("999999990.00"), bet("1", "999999.99", "1000.00").payout());
    }

    @ParameterizedTest(name = "{0} x {1} = {2}")
    @CsvSource({
            // lands exactly on a cent
            "10.00, 1.50, 15.00",
            "0.01, 1.01, 0.01",
            "20, 3, 60.00",
            "50, 2, 100.00",
            // fraction of a cent below one half: truncated
            "10.01, 1.01, 10.11",   // 10.1101
            // exactly half a cent: truncated, HALF_UP would give 0.02
            "0.50, 3.01, 1.50",     // 1.5050
            // .xx99: truncated, HALF_UP would round up
            "9.99, 9.99, 99.80",    // 99.8001 -> exact .80
            "99.99, 1.99, 198.98",  // 198.9801
            "1.11, 1.09, 1.20",     // 1.2099
            "3.33, 3.33, 11.08",    // 11.0889
    })
    void payoutIsTruncatedToTheCentAtScaleTwo(String stake, String odds, String expected) {
        BigDecimal payout = bet("X", stake, odds).payout();

        assertEquals(new BigDecimal(expected), payout);
        assertEquals(2, payout.scale());
        BigDecimal exact = new BigDecimal(stake).multiply(new BigDecimal(odds));
        assertTrue(payout.compareTo(exact) <= 0, "never more than the exact product");
        assertTrue(exact.subtract(payout).compareTo(new BigDecimal("0.01")) < 0, "less than a cent below it");
    }

    // --- Settle against the result (spec bet-settlement "Bets settled when the match finishes") ---

    @Test
    void selectionEqualToResultWinsWithPayout() {
        Settlement settlement = bet("1", "50", "2.10").settle("1", NOW);

        assertEquals(new Settlement(BET_ID, USER_ID, MATCH_ID, Outcome.WON, new BigDecimal("105.00"), NOW),
                settlement);
    }

    @ParameterizedTest
    @CsvSource({"1, X", "1, 2", "X, 1", "X, 2", "2, 1", "2, X"})
    void otherResultLosesWithZeroPayout(String selection, String result) {
        Settlement settlement = bet(selection, "20.00", "3.00").settle(result, NOW);

        assertEquals(Outcome.LOST, settlement.outcome());
        assertEquals(new BigDecimal("0.00"), settlement.payout());
        assertEquals(BET_ID, settlement.betId());
        assertEquals(USER_ID, settlement.userId());
        assertEquals(MATCH_ID, settlement.matchId());
        assertEquals(NOW, settlement.settledAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12", "x", "3"})
    void invalidResultIsRejected(String result) {
        assertRejected("result must be one of", () -> bet("1", "50", "2.10").settle(result, NOW));
    }

    @Test
    void nullResultIsRejected() {
        assertThrows(NullPointerException.class, () -> bet("1", "50", "2.10").settle(null, NOW));
    }

    // --- Validation ---

    @Test
    void valuesAreNormalisedToScaleTwo() {
        AcceptedBet bet = bet("2", "50", "3.4");

        assertEquals(new BigDecimal("50.00"), bet.stake());
        assertEquals(new BigDecimal("3.40"), bet.odds());
    }

    @Test
    void invalidSelectionIsRejected() {
        assertRejected("selection must be one of", () -> bet("12", "50", "2.10"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5"})
    void nonPositiveStakeIsRejected(String stake) {
        assertRejected("stake must be greater than 0 but was " + stake, () -> bet("1", stake, "2.10"));
    }

    @Test
    void stakeWithFractionsOfACentIsRejected() {
        assertRejected("stake must have at most 2 decimal places but was 1.005", () -> bet("1", "1.005", "2.10"));
    }

    @Test
    void oddsBelowMinimumAreRejected() {
        assertRejected("odds must be at least 1.01 but was 1.00", () -> bet("1", "50", "1.00"));
    }

    @Test
    void oddsWithMoreThanTwoDecimalsAreRejected() {
        assertRejected("odds must have at most 2 decimal places but was 2.105", () -> bet("1", "50", "2.105"));
    }

    @Test
    void nullFieldsAreRejected() {
        BigDecimal stake = BigDecimal.TEN;
        BigDecimal odds = new BigDecimal("2.10");
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(null, USER_ID, MATCH_ID, "1", stake, odds, ACCEPTED));
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(BET_ID, null, MATCH_ID, "1", stake, odds, ACCEPTED));
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(BET_ID, USER_ID, null, "1", stake, odds, ACCEPTED));
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(BET_ID, USER_ID, MATCH_ID, null, stake, odds, ACCEPTED));
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(BET_ID, USER_ID, MATCH_ID, "1", null, odds, ACCEPTED));
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(BET_ID, USER_ID, MATCH_ID, "1", stake, null, ACCEPTED));
        assertThrows(NullPointerException.class,
                () -> new AcceptedBet(BET_ID, USER_ID, MATCH_ID, "1", stake, odds, null));
    }
}
