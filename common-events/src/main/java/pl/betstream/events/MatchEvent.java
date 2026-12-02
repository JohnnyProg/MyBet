package pl.betstream.events;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A match lifecycle event on {@link Topics#MATCH_EVENTS}, keyed by {@code matchId}.
 *
 * <p>Every event carries the full match snapshot (teams, kickoff), so a consumer can rebuild the
 * match from any single event. {@code result} is one of {@link Selections#ALL} and is present
 * exactly when {@code type} is {@link MatchEventType#FINISHED}.
 */
public record MatchEvent(
        UUID eventId,
        UUID matchId,
        MatchEventType type,
        String homeTeam,
        String awayTeam,
        Instant kickoffAt,
        String result,
        Instant occurredAt) {

    public MatchEvent {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(homeTeam, "homeTeam must not be null");
        Objects.requireNonNull(awayTeam, "awayTeam must not be null");
        Objects.requireNonNull(kickoffAt, "kickoffAt must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        if (type == MatchEventType.FINISHED) {
            if (result == null) {
                throw new IllegalArgumentException("result must not be null for a FINISHED event");
            }
            if (!Selections.ALL.contains(result)) {
                throw new IllegalArgumentException(
                        "result must be one of " + Selections.ALL + " but was '" + result + "'");
            }
        } else if (result != null) {
            throw new IllegalArgumentException(
                    "only finished matches have a result, but a " + type + " event has result '" + result + "'");
        }
    }
}
