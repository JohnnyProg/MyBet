package pl.betstream.oddsfeed.application;

import java.time.Duration;
import java.util.Objects;

/**
 * Simulator timing.
 *
 * @param matches       number of unfinished matches kept running
 * @param preMatchDelay time from creation to kickoff (STARTED)
 * @param matchDuration time from kickoff to FINISHED
 * @param oddsInterval  time between two odds updates of a match
 */
public record SimulationSettings(int matches, Duration preMatchDelay, Duration matchDuration,
        Duration oddsInterval) {

    public SimulationSettings {
        if (matches < 1) {
            throw new IllegalArgumentException("matches must be at least 1 but was " + matches);
        }
        Objects.requireNonNull(preMatchDelay, "preMatchDelay must not be null");
        Objects.requireNonNull(matchDuration, "matchDuration must not be null");
        Objects.requireNonNull(oddsInterval, "oddsInterval must not be null");
    }
}
