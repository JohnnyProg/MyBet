package pl.betstream.events;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A bet accepted for processing, on {@link Topics#BET_PLACED}, keyed by {@code betId}.
 *
 * <p>{@code selection} is one of {@link Selections#ALL}. {@code stake} is greater than 0 with at
 * most 2 decimal places (money is never rounded silently, so {@code 1.005} is rejected);
 * {@code odds} is at least {@link OddsUpdatedEvent#MIN_PRICE}. Both are normalised to scale 2, so
 * {@code 50} and {@code 50.00} make equal events.
 */
public record BetPlacedEvent(
        UUID eventId,
        UUID betId,
        UUID userId,
        UUID matchId,
        String selection,
        BigDecimal stake,
        BigDecimal odds,
        Instant occurredAt) {

    private static final int SCALE = 2;

    public BetPlacedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(selection, "selection must not be null");
        Objects.requireNonNull(stake, "stake must not be null");
        Objects.requireNonNull(odds, "odds must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        if (!Selections.ALL.contains(selection)) {
            throw new IllegalArgumentException(
                    "selection must be one of " + Selections.ALL + " but was '" + selection + "'");
        }
        if (stake.signum() <= 0) {
            throw new IllegalArgumentException("stake must be greater than 0 but was " + stake.toPlainString());
        }
        if (stake.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    "stake must have at most " + SCALE + " decimal places but was " + stake.toPlainString());
        }
        if (odds.compareTo(OddsUpdatedEvent.MIN_PRICE) < 0) {
            throw new IllegalArgumentException(
                    "odds must be at least " + OddsUpdatedEvent.MIN_PRICE + " but was " + odds.toPlainString());
        }
        stake = stake.setScale(SCALE, RoundingMode.UNNECESSARY);
        odds = odds.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
