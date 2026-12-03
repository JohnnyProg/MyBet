package pl.betstream.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WalletFundsRejectedEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant OCCURRED = Instant.parse("2026-12-03T12:00:00Z");

    private static WalletFundsRejectedEvent event(String amount, String reason) {
        return new WalletFundsRejectedEvent(EVENT_ID, BET_ID, USER_ID, new BigDecimal(amount), reason, OCCURRED);
    }

    private static void assertNullRejected(String field, Runnable creation) {
        NullPointerException e = assertThrows(NullPointerException.class, creation::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }

    // --- Valid funds rejected event ---

    @Test
    void validEventExposesAmountAndReason() {
        WalletFundsRejectedEvent event = event("30", RejectionReasons.INSUFFICIENT_FUNDS);

        assertEquals(new BigDecimal("30.00"), event.amount());
        assertEquals("INSUFFICIENT_FUNDS", event.reason());
        assertEquals(BET_ID, event.betId());
        assertEquals(USER_ID, event.userId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"INSUFFICIENT_FUNDS", "WALLET_NOT_FOUND"})
    void everyReasonIsAccepted(String reason) {
        assertEquals(reason, event("10", reason).reason());
    }

    @Test
    void reasonConstantsMatchContract() {
        assertEquals(List.of("INSUFFICIENT_FUNDS", "WALLET_NOT_FOUND"), RejectionReasons.ALL);
    }

    // --- Unknown reason ---

    @ParameterizedTest
    @ValueSource(strings = {"NO_MONEY", "insufficient_funds", ""})
    void unknownReasonIsRejectedByName(String reason) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> event("30", reason));
        assertTrue(e.getMessage().startsWith("reason "), e.getMessage());
    }

    @Test
    void missingReasonIsRejectedByName() {
        assertNullRejected("reason", () -> event("30", null));
    }

    // --- Invalid amount ---

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005"})
    void invalidAmountIsRejectedByName(String amount) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> event(amount, RejectionReasons.INSUFFICIENT_FUNDS));
        assertTrue(e.getMessage().startsWith("amount "), e.getMessage());
    }

    // --- Missing fields ---

    @Test
    void nullFieldsAreRejectedWithTheirName() {
        BigDecimal amount = BigDecimal.TEN;
        String reason = RejectionReasons.WALLET_NOT_FOUND;
        assertNullRejected("eventId",
                () -> new WalletFundsRejectedEvent(null, BET_ID, USER_ID, amount, reason, OCCURRED));
        assertNullRejected("betId",
                () -> new WalletFundsRejectedEvent(EVENT_ID, null, USER_ID, amount, reason, OCCURRED));
        assertNullRejected("userId",
                () -> new WalletFundsRejectedEvent(EVENT_ID, BET_ID, null, amount, reason, OCCURRED));
        assertNullRejected("amount",
                () -> new WalletFundsRejectedEvent(EVENT_ID, BET_ID, USER_ID, null, reason, OCCURRED));
        assertNullRejected("occurredAt",
                () -> new WalletFundsRejectedEvent(EVENT_ID, BET_ID, USER_ID, amount, reason, null));
    }

    @Test
    void topicConstantMatchesContract() {
        assertEquals("wallet.funds-rejected", Topics.WALLET_FUNDS_REJECTED);
    }
}
