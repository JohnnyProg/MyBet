package pl.betstream.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The stake of a bet was reserved in the user's wallet, on {@link Topics#WALLET_FUNDS_RESERVED},
 * keyed by {@code betId}.
 *
 * <p>{@code amount} is the reserved stake: greater than 0 with at most 2 decimal places, normalised
 * to scale 2.
 */
public record WalletFundsReservedEvent(
        UUID eventId,
        UUID betId,
        UUID userId,
        BigDecimal amount,
        Instant occurredAt) {

    public WalletFundsReservedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        amount = Amounts.requireMoney("amount", amount);
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }
}
