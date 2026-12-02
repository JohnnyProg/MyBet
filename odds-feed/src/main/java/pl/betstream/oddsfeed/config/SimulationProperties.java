package pl.betstream.oddsfeed.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import pl.betstream.oddsfeed.application.SimulationSettings;

/**
 * Simulator settings, {@code betstream.simulation.*}. The defaults show a full match lifecycle in
 * about 2.5 minutes.
 *
 * @param matches       unfinished matches kept running
 * @param preMatchDelay time from creation to kickoff
 * @param matchDuration time from kickoff to the final whistle
 * @param oddsInterval  time between two odds updates of a match
 * @param tick          how often the simulation advances
 */
@ConfigurationProperties("betstream.simulation")
public record SimulationProperties(
        @DefaultValue("5") int matches,
        @DefaultValue("30s") Duration preMatchDelay,
        @DefaultValue("120s") Duration matchDuration,
        @DefaultValue("3s") Duration oddsInterval,
        @DefaultValue("500ms") Duration tick) {

    public SimulationSettings toSettings() {
        return new SimulationSettings(matches, preMatchDelay, matchDuration, oddsInterval);
    }
}
