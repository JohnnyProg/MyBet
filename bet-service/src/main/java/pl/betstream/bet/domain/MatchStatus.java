package pl.betstream.bet.domain;

/** Lifecycle of a match. The declaration order is the only allowed direction of change. */
public enum MatchStatus {
    CREATED,
    STARTED,
    FINISHED;

    /** Whether moving from this status to {@code next} is a step forward. */
    public boolean isBefore(MatchStatus next) {
        return compareTo(next) < 0;
    }
}
