package pl.betstream.bet.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The odds of a match at one version.
 *
 * @param home      price of selection {@code 1}
 * @param draw      price of selection {@code X}
 * @param away      price of selection {@code 2}
 * @param version   per-match version, increasing with every update
 * @param updatedAt when the odds were produced
 */
public record Odds(UUID matchId, String market, BigDecimal home, BigDecimal draw, BigDecimal away, long version,
        Instant updatedAt) {

    public Odds {
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(market, "market must not be null");
        Objects.requireNonNull(home, "home must not be null");
        Objects.requireNonNull(draw, "draw must not be null");
        Objects.requireNonNull(away, "away must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1 but was " + version);
        }
    }

    /** The price of {@code selection}. */
    public BigDecimal price(MatchResult selection) {
        Objects.requireNonNull(selection, "selection must not be null");
        return switch (selection) {
            case HOME_WIN -> home;
            case DRAW -> draw;
            case AWAY_WIN -> away;
        };
    }

    /**
     * Whether these odds replace cached odds of the given version: only a strictly newer version
     * does, so duplicate and out-of-order updates are ignored.
     *
     * @param cachedVersion version of the cached odds, or {@code null} if none are cached
     */
    public boolean supersedes(Long cachedVersion) {
        return cachedVersion == null || version > cachedVersion;
    }
}
