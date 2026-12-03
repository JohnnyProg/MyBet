package pl.betstream.settlement.domain;

import java.util.List;
import java.util.Objects;

/** Codes of the 1X2 market: a bet's selection and a finished match's result. */
public final class Selections {

    /** All codes: home win, draw, away win. */
    public static final List<String> ALL = List.of("1", "X", "2");

    private Selections() {
    }

    /**
     * Returns {@code value} if it is one of {@link #ALL}.
     *
     * @throws IllegalArgumentException if it is not
     */
    public static String require(String name, String value) {
        Objects.requireNonNull(value, name + " must not be null");
        if (!ALL.contains(value)) {
            throw new IllegalArgumentException(name + " must be one of " + ALL + " but was '" + value + "'");
        }
        return value;
    }
}
