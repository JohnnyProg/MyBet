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

class WalletFundsReservedEventTest {

    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant OCCURRED = Instant.parse("2026-12-03T12:00:00Z");

    private static WalletFundsReservedEvent event(String amount) {
        return new WalletFundsReservedEvent(EVENT_ID, BET_ID, USER_ID, new BigDecimal(amount), OCCURRED);
    }

    private static void assertNullRejected(String field, Runnable creation) {
        NullPointerException e = assertThrows(NullPointerException.class, creation::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }

    // --- Valid funds reserved event ---

    @Test
    void validEventExposesNormalisedAmount() {
        WalletFundsReservedEvent event = event("30");

        assertEquals(new BigDecimal("30.00"), event.amount());
        assertEquals(BET_ID, event.betId());
        assertEquals(USER_ID, event.userId());
        assertEquals(OCCURRED, event.occurredAt());
    }

    @Test
    void equalAmountsWrittenDifferentlyMakeEqualEvents() {
        assertEquals(event("30.00"), event("30"));
    }

    // --- Invalid amount ---

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005"})
    void invalidAmountIsRejectedByName(String amount) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> event(amount));
        assertTrue(e.getMessage().startsWith("amount "), e.getMessage());
        assertTrue(e.getMessage().contains(amount), e.getMessage());
    }

    // --- Missing fields ---

    @Test
    void nullFieldsAreRejectedWithTheirName() {
        BigDecimal amount = BigDecimal.TEN;
        assertNullRejected("eventId", () -> new WalletFundsReservedEvent(null, BET_ID, USER_ID, amount, OCCURRED));
        assertNullRejected("betId", () -> new WalletFundsReservedEvent(EVENT_ID, null, USER_ID, amount, OCCURRED));
        assertNullRejected("userId", () -> new WalletFundsReservedEvent(EVENT_ID, BET_ID, null, amount, OCCURRED));
        assertNullRejected("amount", () -> new WalletFundsReservedEvent(EVENT_ID, BET_ID, USER_ID, null, OCCURRED));
        assertNullRejected("occurredAt", () -> new WalletFundsReservedEvent(EVENT_ID, BET_ID, USER_ID, amount, null));
    }

    @Test
    void topicConstantMatchesContract() {
        assertEquals("wallet.funds-reserved", Topics.WALLET_FUNDS_RESERVED);
    }
}
