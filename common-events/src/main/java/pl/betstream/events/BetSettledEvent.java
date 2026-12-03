package pl.betstream.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A bet was settled, on {@link Topics#BET_SETTLED}, keyed by {@code betId}.
 *
 * <p>{@code payout} has at most 2 decimal places (never rounded silently) and is normalised to
 * scale 2. A {@link BetOutcome#WON} event pays more than 0; a {@link BetOutcome#LOST} event pays
 * exactly 0.
 */
public record BetSettledEvent(
        UUID eventId,
        UUID betId,
        UUID userId,
        UUID matchId,
        BetOutcome outcome,
        BigDecimal payout,
        Instant occurredAt) {

    public BetSettledEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");
        payout = Amounts.requireNonNegativeMoney("payout", payout);
        if (outcome == BetOutcome.WON && payout.signum() == 0) {
            throw new IllegalArgumentException("payout must be greater than 0 for a WON bet but was 0.00");
        }
        if (outcome == BetOutcome.LOST && payout.signum() != 0) {
            throw new IllegalArgumentException(
                    "payout must be 0 for a LOST bet but was " + payout.toPlainString());
        }
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }
}
