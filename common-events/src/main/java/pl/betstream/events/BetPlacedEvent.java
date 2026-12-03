package pl.betstream.events;

import java.math.BigDecimal;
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

    public BetPlacedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        selection = Amounts.requireSelection("selection", selection);
        stake = Amounts.requireMoney("stake", stake);
        odds = Amounts.requireOdds("odds", odds);
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }
}
