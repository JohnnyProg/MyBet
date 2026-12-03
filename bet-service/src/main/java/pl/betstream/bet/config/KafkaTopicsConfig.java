package pl.betstream.bet.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import pl.betstream.events.Topics;

/**
 * bet-service owns the topics it produces: Spring's {@code KafkaAdmin} creates {@code bet.placed}
 * and {@code bet.accepted} on startup if missing and leaves existing ones unchanged. The wallet
 * topics it consumes are created by wallet-service; until they exist the listeners wait (Spring's
 * {@code missing-topics-fatal=false}), so start-up order does not matter. Three partitions, like odds-feed's
 * topics; one replica because the local broker is a single node.
 */
@Configuration
public class KafkaTopicsConfig {

    static final int PARTITIONS = 3;
    static final int REPLICAS = 1;

    @Bean
    NewTopic betPlacedTopic() {
        return TopicBuilder.name(Topics.BET_PLACED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    NewTopic betAcceptedTopic() {
        return TopicBuilder.name(Topics.BET_ACCEPTED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
