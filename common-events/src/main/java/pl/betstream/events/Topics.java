package pl.betstream.events;

/** Kafka topic names. Each constant documents the key its messages carry. */
public final class Topics {

    /** {@link MatchEvent} payloads, keyed by {@code matchId}. */
    public static final String MATCH_EVENTS = "match.events";
    /** {@link OddsUpdatedEvent} payloads, keyed by {@code matchId}. */
    public static final String ODDS_UPDATED = "odds.updated";
    /** {@link BetPlacedEvent} payloads, keyed by {@code betId}. */
    public static final String BET_PLACED = "bet.placed";

    private Topics() {
    }
}
