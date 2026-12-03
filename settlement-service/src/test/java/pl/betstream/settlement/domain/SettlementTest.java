package pl.betstream.settlement.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementTest {

    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T14:00:00Z");

    private static Settlement settlement(Outcome outcome, String payout) {
        return new Settlement(BET_ID, USER_ID, MATCH_ID, outcome, new BigDecimal(payout), NOW);
    }

    private static void assertRejected(String expectedInMessage, Runnable action) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, action::run);
        assertTrue(e.getMessage().contains(expectedInMessage), e.getMessage());
    }

    @Test
    void payoutIsNormalisedToScaleTwo() {
        assertEquals(new BigDecimal("105.00"), settlement(Outcome.WON, "105").payout());
        assertEquals(new BigDecimal("0.00"), settlement(Outcome.LOST, "0").payout());
    }

    @Test
    void wonWithZeroPayoutIsRejected() {
        assertRejected("payout must be greater than 0 for a WON bet", () -> settlement(Outcome.WON, "0"));
    }

    @Test
    void wonWithNegativePayoutIsRejected() {
        assertRejected("payout must be greater than 0 for a WON bet", () -> settlement(Outcome.WON, "-1"));
    }

    @Test
    void lostWithPayoutIsRejected() {
        assertRejected("payout must be 0 for a LOST bet but was 10.00", () -> settlement(Outcome.LOST, "10"));
    }

    @Test
    void payoutWithFractionsOfACentIsRejected() {
        assertRejected("payout must have at most 2 decimal places", () -> settlement(Outcome.WON, "1.005"));
    }

    @Test
    void nullFieldsAreRejected() {
        BigDecimal payout = BigDecimal.TEN;
        assertThrows(NullPointerException.class,
                () -> new Settlement(null, USER_ID, MATCH_ID, Outcome.WON, payout, NOW));
        assertThrows(NullPointerException.class,
                () -> new Settlement(BET_ID, null, MATCH_ID, Outcome.WON, payout, NOW));
        assertThrows(NullPointerException.class,
                () -> new Settlement(BET_ID, USER_ID, null, Outcome.WON, payout, NOW));
        assertThrows(NullPointerException.class,
                () -> new Settlement(BET_ID, USER_ID, MATCH_ID, null, payout, NOW));
        assertThrows(NullPointerException.class,
                () -> new Settlement(BET_ID, USER_ID, MATCH_ID, Outcome.WON, null, NOW));
        assertThrows(NullPointerException.class,
                () -> new Settlement(BET_ID, USER_ID, MATCH_ID, Outcome.WON, payout, null));
    }
}
