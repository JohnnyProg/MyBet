package pl.betstream.bet.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Runs {@code @Scheduled} jobs: the outbox relay and the bet stream heartbeat. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties({OutboxProperties.class, StreamProperties.class})
public class SchedulingConfig {
}
