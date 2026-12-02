package pl.betstream.oddsfeed.domain;

import java.math.BigDecimal;
import java.util.Objects;

/** Decimal prices of the three match outcomes: home win, draw, away win. */
public record Prices(BigDecimal home, BigDecimal draw, BigDecimal away) {

    public Prices {
        Objects.requireNonNull(home, "home must not be null");
        Objects.requireNonNull(draw, "draw must not be null");
        Objects.requireNonNull(away, "away must not be null");
    }

    /** Sum of the implied probabilities (1 / price); above 1 by the bookmaker margin. */
    public double overround() {
        return 1 / home.doubleValue() + 1 / draw.doubleValue() + 1 / away.doubleValue();
    }
}
