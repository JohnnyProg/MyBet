package pl.betstream.wallet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One entry of a wallet's append-only ledger: every balance change is recorded by exactly one
 * entry. Every entry except a {@link LedgerEntryType#DEPOSIT} names the bet it belongs to.
 * {@code amount} is greater than 0, scale 2.
 */
public record LedgerEntry(
        UUID id,
        UUID userId,
        LedgerEntryType type,
        BigDecimal amount,
        Optional<UUID> betId,
        Instant createdAt) {

    public LedgerEntry {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(type, "type must not be null");
        amount = Money.requireAmount("amount", amount);
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        if ((type != LedgerEntryType.DEPOSIT) != betId.isPresent()) {
            throw new IllegalArgumentException(
                    "betId must be present exactly for entries other than " + LedgerEntryType.DEPOSIT + ", but "
                            + type + " entry had " + betId.map(UUID::toString).orElse("none"));
        }
    }

    /** A deposit of {@code amount} (at most {@link Money#MAX_DEPOSIT}). */
    public static LedgerEntry deposit(UUID id, UUID userId, BigDecimal amount, Instant now) {
        return new LedgerEntry(id, userId, LedgerEntryType.DEPOSIT, Money.requireDeposit("amount", amount),
                Optional.empty(), now);
    }

    /** The reservation of bet {@code betId}'s stake. */
    public static LedgerEntry reservation(UUID id, UUID userId, UUID betId, BigDecimal amount, Instant now) {
        Objects.requireNonNull(betId, "betId must not be null");
        return new LedgerEntry(id, userId, LedgerEntryType.RESERVE, amount, Optional.of(betId), now);
    }

    /** The payout of bet {@code betId}, which won {@code payout}. */
    public static LedgerEntry payout(UUID id, UUID userId, UUID betId, BigDecimal payout, Instant now) {
        Objects.requireNonNull(betId, "betId must not be null");
        return new LedgerEntry(id, userId, LedgerEntryType.PAYOUT, payout, Optional.of(betId), now);
    }

    /** The loss of bet {@code betId}'s reserved stake. */
    public static LedgerEntry settlementLoss(UUID id, UUID userId, UUID betId, BigDecimal stake, Instant now) {
        Objects.requireNonNull(betId, "betId must not be null");
        return new LedgerEntry(id, userId, LedgerEntryType.SETTLEMENT_LOSS, stake, Optional.of(betId), now);
    }
}
