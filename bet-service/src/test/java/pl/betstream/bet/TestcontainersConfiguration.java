package pl.betstream.bet;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.kafka.config.TopicBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.Topics;

/**
 * Infrastructure for integration tests, with the Compose stack's images. Import the whole class for
 * a full application context, or a single nested configuration for a slice test. Containers are
 * beans, so Spring stops them only after the beans using them have shut down; contexts (and with
 * them containers) are cached and shared by test classes with the same configuration.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import({TestcontainersConfiguration.Postgres.class, TestcontainersConfiguration.Redis.class,
        TestcontainersConfiguration.Kafka.class})
public class TestcontainersConfiguration {

    /** PostgreSQL with bet-service's database and role, like the Compose stack. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Postgres {

        @Bean
        @ServiceConnection
        PostgreSQLContainer<?> postgresContainer() {
            return new PostgreSQLContainer<>("postgres:17.12-alpine")
                    .withDatabaseName("bet_db")
                    .withUsername("bet")
                    .withPassword("bet");
        }
    }

    /** Redis, like the Compose stack. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Redis {

        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redisContainer() {
            return new GenericContainer<>("redis:7.4.12-alpine").withExposedPorts(6379);
        }
    }

    /**
     * Kafka like the Compose stack: no automatic topic creation. In production odds-feed creates the
     * match and odds topics and wallet-service the wallet topics; here the same definitions are
     * declared so they exist before the listeners start.
     */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Kafka {

        @Bean
        @ServiceConnection
        KafkaContainer kafkaContainer() {
            return new KafkaContainer("apache/kafka:4.4.0").withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
        }

        @Bean
        NewTopic matchEventsTopic() {
            return TopicBuilder.name(Topics.MATCH_EVENTS).partitions(3).replicas(1).build();
        }

        @Bean
        NewTopic oddsUpdatedTopic() {
            return TopicBuilder.name(Topics.ODDS_UPDATED).partitions(3).replicas(1).build();
        }

        @Bean
        NewTopic walletFundsReservedTopic() {
            return TopicBuilder.name(Topics.WALLET_FUNDS_RESERVED).partitions(3).replicas(1).build();
        }

        @Bean
        NewTopic walletFundsRejectedTopic() {
            return TopicBuilder.name(Topics.WALLET_FUNDS_REJECTED).partitions(3).replicas(1).build();
        }

        @Bean
        NewTopic betSettledTopic() {
            return TopicBuilder.name(Topics.BET_SETTLED).partitions(3).replicas(1).build();
        }
    }
}
