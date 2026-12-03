package pl.betstream.settlement.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import pl.betstream.events.Topics;

/**
 * settlement-service owns the topic it produces: Spring's {@code KafkaAdmin} creates
 * {@code bet.settled} on startup if missing and leaves an existing one unchanged. Three partitions
 * like the other topics; one replica because the local broker is a single node. It also creates the
 * dead-letter topics of the topics it consumes ({@code bet.accepted.DLT}, {@code match.events.DLT});
 * another service declaring the same one is harmless.
 */
@Configuration
public class KafkaTopicsConfig {

    static final int PARTITIONS = 3;
    static final int REPLICAS = 1;

    @Bean
    NewTopic betSettledTopic() {
        return TopicBuilder.name(Topics.BET_SETTLED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    NewTopic betAcceptedDeadLetterTopic() {
        return TopicBuilder.name(KafkaConsumerConfig.deadLetterTopic(Topics.BET_ACCEPTED))
                .partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    NewTopic matchEventsDeadLetterTopic() {
        return TopicBuilder.name(KafkaConsumerConfig.deadLetterTopic(Topics.MATCH_EVENTS))
                .partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
