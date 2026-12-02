package pl.betstream.oddsfeed.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

/**
 * One simulated match, driven by the time passed in. Moves CREATED → STARTED → FINISHED one step at
 * a time, never skipping or going back, and produces odds with a per-match version starting at 1
 * while it has not finished.
 */
public final class SimulatedMatch {

    private final UUID id;
    private final String homeTeam;
    private final String awayTeam;
    private final MatchSchedule schedule;
    private final OddsModel oddsModel;
    private final RandomGenerator random;

    private MatchStatus status = MatchStatus.CREATED;
    private MatchResult result;
    private long oddsVersion;
    private Instant nextOddsAt;

    private SimulatedMatch(UUID id, String homeTeam, String awayTeam, Instant createdAt, MatchSchedule schedule,
            RandomGenerator random) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.homeTeam = Objects.requireNonNull(homeTeam, "homeTeam must not be null");
        this.awayTeam = Objects.requireNonNull(awayTeam, "awayTeam must not be null");
        this.schedule = Objects.requireNonNull(schedule, "schedule must not be null");
        this.random = Objects.requireNonNull(random, "random must not be null");
        this.oddsModel = OddsModel.randomStart(random);
        this.nextOddsAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    /** A new match in status CREATED whose first odds are due immediately. */
    public static SimulatedMatch create(UUID id, String homeTeam, String awayTeam, Instant createdAt,
            MatchSchedule schedule, RandomGenerator random) {
        return new SimulatedMatch(id, homeTeam, awayTeam, createdAt, schedule, random);
    }

    /**
     * Moves the match one lifecycle step forward if the schedule says it is due at {@code now}.
     * Call repeatedly until it returns empty to catch up; a result is drawn on FINISHED.
     *
     * @return the new status, or empty if nothing changed
     */
    public Optional<MatchStatus> advance(Instant now) {
        if (schedule.statusAt(now).compareTo(status) <= 0) {
            return Optional.empty();
        }
        status = MatchStatus.values()[status.ordinal() + 1];
        if (status == MatchStatus.FINISHED) {
            result = MatchResult.values()[random.nextInt(MatchResult.values().length)];
        }
        return Optional.of(status);
    }

    /** Whether an odds update is due at {@code now}; never after the match has finished. */
    public boolean oddsDue(Instant now) {
        return status != MatchStatus.FINISHED && !now.isBefore(nextOddsAt);
    }

    /**
     * Produces the next odds update: version increased by exactly 1, new prices. The update after
     * that is due one odds interval later.
     *
     * @throws IllegalStateException if the match has finished
     */
    public OddsQuote nextOdds(Instant now) {
        if (status == MatchStatus.FINISHED) {
            throw new IllegalStateException("match " + id + " has finished; no more odds");
        }
        Prices prices = oddsVersion == 0 ? oddsModel.prices() : oddsModel.step();
        oddsVersion++;
        Instant next = nextOddsAt.plus(schedule.oddsInterval());
        nextOddsAt = next.isAfter(now) ? next : now.plus(schedule.oddsInterval());
        return new OddsQuote(oddsVersion, prices);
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

    /** Kickoff time, which is when the match starts. */
    public Instant kickoffAt() {
        return schedule.startsAt();
    }

    public MatchStatus status() {
        return status;
    }

    /** The result once FINISHED, otherwise empty. */
    public Optional<MatchResult> result() {
        return Optional.ofNullable(result);
    }

    /** Version of the last odds produced; 0 before the first. */
    public long oddsVersion() {
        return oddsVersion;
    }
}
