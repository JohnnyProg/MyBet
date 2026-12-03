package pl.betstream.settlement.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The final result of one bet. {@code payout} is at scale 2: greater than 0 for
 * {@link Outcome#WON}, exactly 0 for {@link Outcome#LOST}. A settlement never changes.
 */
public record Settlement(
        UUID betId,
        UUID userId,
        UUID matchId,
        Outcome outcome,
        BigDecimal payout,
        Instant settledAt) {

    static final int SCALE = 2;

    public Settlement {
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(payout, "payout must not be null");
        Objects.requireNonNull(settledAt, "settledAt must not be null");
        if (payout.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    "payout must have at most " + SCALE + " decimal places but was " + payout.toPlainString());
        }
        payout = payout.setScale(SCALE, RoundingMode.UNNECESSARY);
        if (outcome == Outcome.WON && payout.signum() <= 0) {
            throw new IllegalArgumentException(
                    "payout must be greater than 0 for a WON bet but was " + payout.toPlainString());
        }
        if (outcome == Outcome.LOST && payout.signum() != 0) {
            throw new IllegalArgumentException("payout must be 0 for a LOST bet but was " + payout.toPlainString());
        }
    }
}
