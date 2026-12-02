package pl.betstream.oddsfeed.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * When a match starts and finishes, and how often its odds are updated.
 *
 * @param startsAt     when the match moves to {@link MatchStatus#STARTED}; also its kickoff time
 * @param finishesAt   when the match moves to {@link MatchStatus#FINISHED}
 * @param oddsInterval time between two odds updates
 */
public record MatchSchedule(Instant startsAt, Instant finishesAt, Duration oddsInterval) {

    public MatchSchedule {
        Objects.requireNonNull(startsAt, "startsAt must not be null");
        Objects.requireNonNull(finishesAt, "finishesAt must not be null");
        Objects.requireNonNull(oddsInterval, "oddsInterval must not be null");
        if (finishesAt.isBefore(startsAt)) {
            throw new IllegalArgumentException("finishesAt must not be before startsAt");
        }
        if (oddsInterval.isNegative() || oddsInterval.isZero()) {
            throw new IllegalArgumentException("oddsInterval must be positive but was " + oddsInterval);
        }
    }

    /** A schedule for a match created at {@code createdAt}. */
    public static MatchSchedule of(Instant createdAt, Duration preMatchDelay, Duration matchDuration,
            Duration oddsInterval) {
        Instant startsAt = createdAt.plus(preMatchDelay);
        return new MatchSchedule(startsAt, startsAt.plus(matchDuration), oddsInterval);
    }

    /** The status a match following this schedule should have at {@code now}. */
    MatchStatus statusAt(Instant now) {
        if (now.isBefore(startsAt)) {
            return MatchStatus.CREATED;
        }
        return now.isBefore(finishesAt) ? MatchStatus.STARTED : MatchStatus.FINISHED;
    }
}
