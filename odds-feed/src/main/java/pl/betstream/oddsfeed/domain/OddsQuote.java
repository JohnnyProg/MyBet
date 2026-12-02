package pl.betstream.oddsfeed.domain;

import java.util.Objects;

/** One odds update of a match: its per-match version and the prices. */
public record OddsQuote(long version, Prices prices) {

    public OddsQuote {
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1 but was " + version);
        }
        Objects.requireNonNull(prices, "prices must not be null");
    }
}
