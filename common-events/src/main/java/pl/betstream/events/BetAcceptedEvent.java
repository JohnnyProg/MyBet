package pl.betstream.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A bet whose stake was reserved, on {@link Topics#BET_ACCEPTED}, keyed by {@code matchId}.
 *
 * <p>Carries the whole bet so settlement can build its projection from this event alone. Same
 * rules as {@link BetPlacedEvent}: {@code selection} is one of {@link Selections#ALL},
 * {@code stake} greater than 0 with at most 2 decimal places, {@code odds} at least
 * {@link OddsUpdatedEvent#MIN_PRICE}; both normalised to scale 2.
 */
public record BetAcceptedEvent(
        UUID eventId,
        UUID betId,
        UUID userId,
        UUID matchId,
        String selection,
        BigDecimal stake,
        BigDecimal odds,
        Instant occurredAt) {

    public BetAcceptedEvent {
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
