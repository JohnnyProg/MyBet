package pl.betstream.bet.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A match in bet-service's catalog. Its status only moves forward, CREATED → STARTED → FINISHED;
 * {@link #apply} ignores anything else, which makes duplicate, replayed and stale events harmless.
 * The result is set when the match finishes and never changes afterwards.
 */
public final class Match {

    private final UUID id;
    private String homeTeam;
    private String awayTeam;
    private Instant kickoffAt;
    private MatchStatus status;
    private MatchResult result;

    private Match(MatchSnapshot snapshot) {
        this.id = snapshot.matchId();
        take(snapshot);
    }

    /** A match first seen through {@code snapshot}, whatever its status. */
    public static Match from(MatchSnapshot snapshot) {
        return new Match(Objects.requireNonNull(snapshot, "snapshot must not be null"));
    }

    /** Rebuilds a stored match; validated like a snapshot. */
    public static Match restore(UUID id, String homeTeam, String awayTeam, Instant kickoffAt, MatchStatus status,
            MatchResult result) {
        return from(new MatchSnapshot(id, homeTeam, awayTeam, kickoffAt, status, result));
    }

    /**
     * Applies a newer snapshot of this match.
     *
     * @return {@code true} if the status moved forward and the match changed; {@code false} if the
     *         snapshot's status is the same or earlier, in which case nothing changes
     * @throws IllegalArgumentException if the snapshot belongs to another match
     */
    public boolean apply(MatchSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        if (!id.equals(snapshot.matchId())) {
            throw new IllegalArgumentException("snapshot of match " + snapshot.matchId() + " applied to match " + id);
        }
        if (!status.isBefore(snapshot.status())) {
            return false;
        }
        take(snapshot);
        return true;
    }

    private void take(MatchSnapshot snapshot) {
        this.homeTeam = snapshot.homeTeam();
        this.awayTeam = snapshot.awayTeam();
        this.kickoffAt = snapshot.kickoffAt();
        this.status = snapshot.status();
        this.result = snapshot.result();
    }

    public UUID id() {
        return id;
    }

    public String homeTeam() {
        return homeTeam;
    }

    public String awayTeam() {
        return awayTeam;
    }

    public Instant kickoffAt() {
        return kickoffAt;
    }

    public MatchStatus status() {
        return status;
    }

    /** The result once FINISHED, otherwise empty. */
    public Optional<MatchResult> result() {
        return Optional.ofNullable(result);
    }

    /** The current state as a snapshot. */
    public MatchSnapshot snapshot() {
        return new MatchSnapshot(id, homeTeam, awayTeam, kickoffAt, status, result);
    }

    @Override
    public String toString() {
        return "Match" + snapshot();
    }
}
