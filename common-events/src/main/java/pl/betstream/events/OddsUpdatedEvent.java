package pl.betstream.events;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * New odds for a match on {@link Topics#ODDS_UPDATED}, keyed by {@code matchId}.
 *
 * <p>{@code odds} holds exactly the selections {@link Selections#ALL} of market
 * {@link Markets#ONE_X_TWO}; every price is at least {@link #MIN_PRICE} and is normalised to scale
 * 2, so {@code 2.1} and {@code 2.10} make equal events. {@code version} starts at 1 and increases
 * per match; consumers use it to ignore duplicate and out-of-order updates.
 */
public record OddsUpdatedEvent(
        UUID eventId,
        UUID matchId,
        String market,
        Map<String, BigDecimal> odds,
        long version,
        Instant occurredAt) {

    /** Lowest valid price. */
    public static final BigDecimal MIN_PRICE = new BigDecimal("1.01");

    private static final int PRICE_SCALE = 2;

    public OddsUpdatedEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(market, "market must not be null");
        Objects.requireNonNull(odds, "odds must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        if (!Markets.ONE_X_TWO.equals(market)) {
            throw new IllegalArgumentException(
                    "market must be '" + Markets.ONE_X_TWO + "' but was '" + market + "'");
        }
        for (String key : odds.keySet()) {
            if (!Selections.ALL.contains(key)) {
                throw new IllegalArgumentException(
                        "odds contain unknown selection '" + key + "'; expected exactly " + Selections.ALL);
            }
        }
        Map<String, BigDecimal> normalised = new LinkedHashMap<>();
        for (String selection : Selections.ALL) {
            BigDecimal price = odds.get(selection);
            if (price == null) {
                throw new IllegalArgumentException("odds are missing selection '" + selection + "'");
            }
            if (price.compareTo(MIN_PRICE) < 0) {
                throw new IllegalArgumentException("price for selection '" + selection
                        + "' must be at least " + MIN_PRICE + " but was " + price.toPlainString());
            }
            normalised.put(selection, price.setScale(PRICE_SCALE, RoundingMode.HALF_UP));
        }
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1 but was " + version);
        }
        odds = Collections.unmodifiableMap(normalised);
    }
}
