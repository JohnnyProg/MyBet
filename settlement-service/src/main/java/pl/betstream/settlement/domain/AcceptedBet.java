package pl.betstream.settlement.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A bet whose stake the wallet reserved, as settlement-service's projection keeps it. Stake is
 * greater than 0 with at most 2 decimal places (never rounded); odds are at least 1.01; both are
 * kept at scale 2.
 */
public record AcceptedBet(
        UUID betId,
        UUID userId,
        UUID matchId,
        String selection,
        BigDecimal stake,
        BigDecimal odds,
        Instant acceptedAt) {

    private static final int SCALE = Settlement.SCALE;
    private static final BigDecimal MIN_ODDS = new BigDecimal("1.01");

    public AcceptedBet {
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        selection = Selections.require("selection", selection);
        stake = validStake(stake);
        odds = validOdds(odds);
        Objects.requireNonNull(acceptedAt, "acceptedAt must not be null");
    }

    /**
     * Settles this bet against the match result: {@link Outcome#WON} with {@link #payout()} when
     * the selection equals {@code result}, {@link Outcome#LOST} with 0.00 otherwise.
     *
     * @throws IllegalArgumentException if {@code result} is not one of {@link Selections#ALL}
     */
    public Settlement settle(String result, Instant now) {
        Selections.require("result", result);
        Objects.requireNonNull(now, "now must not be null");
        return selection.equals(result)
                ? new Settlement(betId, userId, matchId, Outcome.WON, payout(), now)
                : new Settlement(betId, userId, matchId, Outcome.LOST, BigDecimal.ZERO, now);
    }

    /**
     * What this bet pays if it wins: {@code stake × odds}, exact (scale 4), then truncated to the
     * cent ({@link RoundingMode#DOWN}), so the house never pays a fraction of a cent it does not owe.
     * Always at least 0.01, as stake ≥ 0.01 and odds ≥ 1.01.
     */
    public BigDecimal payout() {
        return stake.multiply(odds).setScale(SCALE, RoundingMode.DOWN);
    }

    private static BigDecimal validStake(BigDecimal stake) {
        Objects.requireNonNull(stake, "stake must not be null");
        if (stake.signum() <= 0) {
            throw new IllegalArgumentException("stake must be greater than 0 but was " + stake.toPlainString());
        }
        if (stake.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    "stake must have at most " + SCALE + " decimal places but was " + stake.toPlainString());
        }
        return stake.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal validOdds(BigDecimal odds) {
        Objects.requireNonNull(odds, "odds must not be null");
        if (odds.compareTo(MIN_ODDS) < 0) {
            throw new IllegalArgumentException("odds must be at least " + MIN_ODDS + " but was " + odds.toPlainString());
        }
        if (odds.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    "odds must have at most " + SCALE + " decimal places but was " + odds.toPlainString());
        }
        return odds.setScale(SCALE, RoundingMode.UNNECESSARY);
    }
}
