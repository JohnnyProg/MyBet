package pl.betstream.wallet.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * A user's money: {@code available} can be bet, {@code reserved} is held for pending bets. Both are
 * never negative and kept at scale 2.
 *
 * <p>Immutable: operations return a new wallet carrying the same {@code version}; the persistence
 * adapter's optimistic lock increments it on save, so a wallet changed concurrently is never
 * overwritten.
 */
public final class Wallet {

    private final UUID userId;
    private final BigDecimal available;
    private final BigDecimal reserved;
    private final long version;

    private Wallet(UUID userId, BigDecimal available, BigDecimal reserved, long version) {
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.available = Money.requireBalance("available", available);
        this.reserved = Money.requireBalance("reserved", reserved);
        if (version < 0) {
            throw new IllegalArgumentException("version must not be negative but was " + version);
        }
        this.version = version;
    }

    /** A new, empty wallet. */
    public static Wallet open(UUID userId) {
        return new Wallet(userId, Money.ZERO, Money.ZERO, 0);
    }

    /** Rebuilds a stored wallet. */
    public static Wallet restore(UUID userId, BigDecimal available, BigDecimal reserved, long version) {
        return new Wallet(userId, available, reserved, version);
    }

    /**
     * Adds {@code amount} to {@code available}.
     *
     * @throws IllegalArgumentException if the amount is not a valid deposit (see {@link Money#requireDeposit})
     */
    public Wallet deposit(BigDecimal amount) {
        BigDecimal valid = Money.requireDeposit("amount", amount);
        return new Wallet(userId, available.add(valid), reserved, version);
    }

    /**
     * Moves {@code amount} from {@code available} to {@code reserved}.
     *
     * @throws InsufficientFundsException if {@code available} is lower than the amount
     * @throws IllegalArgumentException   if the amount is not a valid amount (see {@link Money#requireAmount})
     */
    public Wallet reserve(BigDecimal amount) {
        BigDecimal valid = Money.requireAmount("amount", amount);
        if (available.compareTo(valid) < 0) {
            throw new InsufficientFundsException(userId, available, valid);
        }
        return new Wallet(userId, available.subtract(valid), reserved.add(valid), version);
    }

    /**
     * A bet won: releases its {@code stake} from {@code reserved} and adds {@code payout} to
     * {@code available}.
     *
     * @throws IllegalStateException    if {@code reserved} is lower than the stake
     * @throws IllegalArgumentException if an amount is not a valid amount (see {@link Money#requireAmount})
     */
    public Wallet settleWin(BigDecimal stake, BigDecimal payout) {
        BigDecimal validStake = releasable(stake);
        BigDecimal validPayout = Money.requireAmount("payout", payout);
        return new Wallet(userId, available.add(validPayout), reserved.subtract(validStake), version);
    }

    /**
     * A bet lost: removes its {@code stake} from {@code reserved}; {@code available} is unchanged.
     *
     * @throws IllegalStateException    if {@code reserved} is lower than the stake
     * @throws IllegalArgumentException if the stake is not a valid amount (see {@link Money#requireAmount})
     */
    public Wallet settleLoss(BigDecimal stake) {
        return new Wallet(userId, available, reserved.subtract(releasable(stake)), version);
    }

    private BigDecimal releasable(BigDecimal stake) {
        BigDecimal valid = Money.requireAmount("stake", stake);
        if (reserved.compareTo(valid) < 0) {
            throw new IllegalStateException("wallet " + userId + " has only " + reserved.toPlainString()
                    + " reserved, cannot release a stake of " + valid.toPlainString());
        }
        return valid;
    }

    public UUID userId() {
        return userId;
    }

    public BigDecimal available() {
        return available;
    }

    public BigDecimal reserved() {
        return reserved;
    }

    public long version() {
        return version;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Wallet w && userId.equals(w.userId) && available.equals(w.available)
                && reserved.equals(w.reserved) && version == w.version;
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, available, reserved, version);
    }

    @Override
    public String toString() {
        return "Wallet[userId=" + userId + ", available=" + available + ", reserved=" + reserved
                + ", version=" + version + "]";
    }
}
