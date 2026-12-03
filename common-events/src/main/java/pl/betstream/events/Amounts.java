package pl.betstream.events;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Shared validation of money amounts in event contracts. */
final class Amounts {

    static final int SCALE = 2;

    private Amounts() {
    }

    /**
     * Requires a money amount: not null, greater than 0, at most 2 decimal places (never rounded
     * silently, so {@code 1.005} is rejected). Returns it normalised to scale 2.
     */
    static BigDecimal requireMoney(String name, BigDecimal value) {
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

    /**
     * Requires a money amount that may be 0: not null, not negative, at most 2 decimal places
     * (never rounded silently). Returns it normalised to scale 2.
     */
    static BigDecimal requireNonNegativeMoney(String name, BigDecimal value) {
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

    /** Requires odds of at least {@link OddsUpdatedEvent#MIN_PRICE}; returns them normalised to scale 2. */
    static BigDecimal requireOdds(String name, BigDecimal value) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.compareTo(OddsUpdatedEvent.MIN_PRICE) < 0) {
            throw new IllegalArgumentException(
                    name + " must be at least " + OddsUpdatedEvent.MIN_PRICE + " but was " + value.toPlainString());
        }
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Requires one of {@link Selections#ALL}. */
    static String requireSelection(String name, String value) {
        Objects.requireNonNull(value, name + " must not be null");
        if (!Selections.ALL.contains(value)) {
            throw new IllegalArgumentException(
                    name + " must be one of " + Selections.ALL + " but was '" + value + "'");
        }
        return value;
    }
}
