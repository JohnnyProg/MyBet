package pl.betstream.events;

/** Lifecycle transitions of a match, published on {@link Topics#MATCH_EVENTS}. */
public enum MatchEventType {
    CREATED,
    STARTED,
    FINISHED
}
