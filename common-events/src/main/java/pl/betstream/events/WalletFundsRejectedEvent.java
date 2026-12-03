package pl.betstream.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The stake of a bet could not be reserved, on {@link Topics#WALLET_FUNDS_REJECTED}, keyed by
 * {@code betId}.
 *
 * <p>{@code amount} is the requested stake (same rules as in {@link WalletFundsReservedEvent});
 * {@code reason} is one of {@link RejectionReasons#ALL}.
 */
public record WalletFundsRejectedEvent(
        UUID eventId,
        UUID betId,
        UUID userId,
        BigDecimal amount,
        String reason,
        Instant occurredAt) {

    public WalletFundsRejectedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        amount = Amounts.requireMoney("amount", amount);
        Objects.requireNonNull(reason, "reason must not be null");
        if (!RejectionReasons.ALL.contains(reason)) {
            throw new IllegalArgumentException(
                    "reason must be one of " + RejectionReasons.ALL + " but was '" + reason + "'");
        }
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }
}
