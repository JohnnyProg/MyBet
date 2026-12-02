package pl.betstream.oddsfeed.adapters.inbound;

import java.time.Clock;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;
import pl.betstream.oddsfeed.application.SimulationService;
import pl.betstream.oddsfeed.config.SimulationProperties;

/**
 * Drives the simulation: calls {@link SimulationService#tick} every
 * {@code betstream.simulation.tick} (fixed delay) on Spring's single scheduler thread, so all
 * events are generated and sent in order.
 */
@Component
public class SimulationScheduler implements SchedulingConfigurer {

    private final SimulationService simulation;
    private final Clock clock;
    private final SimulationProperties properties;

    public SimulationScheduler(SimulationService simulation, Clock clock, SimulationProperties properties) {
        this.simulation = simulation;
        this.clock = clock;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(() -> simulation.tick(clock.instant()), properties.tick());
    }
}
