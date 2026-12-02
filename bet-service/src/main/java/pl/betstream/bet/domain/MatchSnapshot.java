package pl.betstream.bet.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The full state of a match as reported by one lifecycle event. {@code result} is present exactly
 * when {@code status} is {@link MatchStatus#FINISHED}.
 */
public record MatchSnapshot(UUID matchId, String homeTeam, String awayTeam, Instant kickoffAt, MatchStatus status,
        MatchResult result) {

    public MatchSnapshot {
        Objects.requireNonNull(matchId, "matchId must not be null");
        Objects.requireNonNull(homeTeam, "homeTeam must not be null");
        Objects.requireNonNull(awayTeam, "awayTeam must not be null");
        Objects.requireNonNull(kickoffAt, "kickoffAt must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if ((status == MatchStatus.FINISHED) != (result != null)) {
            throw new IllegalArgumentException(
                    "a match has a result exactly when it is FINISHED, but status is " + status + " and result " + result);
        }
    }
}
