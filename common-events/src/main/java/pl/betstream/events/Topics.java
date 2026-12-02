package pl.betstream.events;

/** Kafka topic names. Every message on these topics is keyed by its payload's {@code matchId}. */
public final class Topics {

    /** {@link MatchEvent} payloads. */
    public static final String MATCH_EVENTS = "match.events";
    /** {@link OddsUpdatedEvent} payloads. */
    public static final String ODDS_UPDATED = "odds.updated";

    private Topics() {
    }
}
