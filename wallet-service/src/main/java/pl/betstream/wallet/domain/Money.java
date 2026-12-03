package pl.betstream.wallet.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Validation of money amounts: greater than 0, at most 2 decimal places (never rounded silently,
 * so {@code 1.005} is rejected), normalised to scale 2. A single deposit is at most
 * {@link #MAX_DEPOSIT}.
 */
public final class Money {

    public static final int SCALE = 2;
    public static final BigDecimal MAX_DEPOSIT = new BigDecimal("1000000.00");
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);

    private Money() {
    }

    /**
     * Returns {@code value} at scale 2.
     *
     * @throws IllegalArgumentException if it is not greater than 0 or has more than 2 decimals
     */
    public static BigDecimal requireAmount(String name, BigDecimal value) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be greater than 0 but was " + value.toPlainString());
        }
        if (value.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    name + " must have at most " + SCALE + " decimal places but was " + value.toPlainString());
        }
        return value.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    /** Like {@link #requireAmount}, and at most {@link #MAX_DEPOSIT}. */
    public static BigDecimal requireDeposit(String name, BigDecimal value) {
        BigDecimal amount = requireAmount(name, value);
        if (amount.compareTo(MAX_DEPOSIT) > 0) {
            throw new IllegalArgumentException(
                    name + " must be at most " + MAX_DEPOSIT.toPlainString() + " but was " + value.toPlainString());
        }
        return amount;
    }

    /** Returns {@code value} at scale 2; it must be at least 0 with at most 2 decimals. */
    static BigDecimal requireBalance(String name, BigDecimal value) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() < 0) {
            throw new IllegalArgumentException(name + " must not be negative but was " + value.toPlainString());
        }
        if (value.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    name + " must have at most " + SCALE + " decimal places but was " + value.toPlainString());
        }
        return value.setScale(SCALE, RoundingMode.UNNECESSARY);
    }
}
