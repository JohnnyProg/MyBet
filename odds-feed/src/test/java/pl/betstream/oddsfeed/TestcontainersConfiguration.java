package pl.betstream.oddsfeed;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Kafka for integration tests, same image as the Compose stack and, like it, with automatic topic
 * creation disabled. As a bean, the container is stopped only after the application context (and
 * its producer) has shut down, so shutdown never waits for a broker that is already gone.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return new KafkaContainer("apache/kafka:4.4.0").withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
    }
}
