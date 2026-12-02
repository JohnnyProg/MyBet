package pl.betstream.oddsfeed.config;

import java.time.Clock;
import java.time.Duration;
import java.util.random.RandomGenerator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import pl.betstream.oddsfeed.application.SimulationService;
import pl.betstream.oddsfeed.application.port.out.EventPublisher;

/** Wires the simulation; time and randomness are beans so tests can replace them. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(SimulationProperties.class)
public class SimulationConfig {

    /** UTC, millisecond precision: readable event timestamps that every consumer can store exactly. */
    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofMillis(1));
    }

    @Bean
    RandomGenerator randomGenerator() {
        return RandomGenerator.getDefault();
    }

    @Bean
    SimulationService simulationService(EventPublisher publisher, SimulationProperties properties,
            RandomGenerator random) {
        return new SimulationService(publisher, properties.toSettings(), random);
    }
}
