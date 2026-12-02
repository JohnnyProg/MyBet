package pl.betstream.oddsfeed.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * Generates plausible, changing 1X2 prices for one match.
 *
 * <p>The model keeps the "true" outcome probabilities. Every {@link #step()} moves each of them by
 * a small random amount, keeps each at least {@value #MIN_PROBABILITY} and renormalises them to a
 * sum of 1. A price is {@code 1 / (p * MARGIN)} rounded to 2 decimals and at least 1.01, so the
 * overround stays close to {@value #MARGIN}.
 */
public final class OddsModel {

    static final double MARGIN = 1.05;
    static final double MIN_PROBABILITY = 0.02;
    static final double STEP_STD_DEV = 0.02;
    static final BigDecimal MIN_PRICE = new BigDecimal("1.01");

    private final RandomGenerator random;
    private double home;
    private double draw;
    private double away;

    OddsModel(double home, double draw, double away, RandomGenerator random) {
        this.random = Objects.requireNonNull(random, "random must not be null");
        setNormalised(home, draw, away);
    }

    /** A model with random starting probabilities: home 30–55%, draw 22–30%, away the rest. */
    public static OddsModel randomStart(RandomGenerator random) {
        double home = 0.30 + random.nextDouble() * 0.25;
        double draw = 0.22 + random.nextDouble() * 0.08;
        return new OddsModel(home, draw, 1 - home - draw, random);
    }

    /** Prices for the current probabilities. */
    public Prices prices() {
        return new Prices(price(home), price(draw), price(away));
    }

    /** Applies one random-walk step and returns the new prices. */
    public Prices step() {
        setNormalised(
                home + random.nextGaussian() * STEP_STD_DEV,
                draw + random.nextGaussian() * STEP_STD_DEV,
                away + random.nextGaussian() * STEP_STD_DEV);
        return prices();
    }

    private void setNormalised(double home, double draw, double away) {
        double h = Math.max(home, MIN_PROBABILITY);
        double d = Math.max(draw, MIN_PROBABILITY);
        double a = Math.max(away, MIN_PROBABILITY);
        double sum = h + d + a;
        this.home = h / sum;
        this.draw = d / sum;
        this.away = a / sum;
    }

    private static BigDecimal price(double probability) {
        BigDecimal price = BigDecimal.valueOf(1 / (probability * MARGIN)).setScale(2, RoundingMode.HALF_UP);
        return price.max(MIN_PRICE);
    }
}
