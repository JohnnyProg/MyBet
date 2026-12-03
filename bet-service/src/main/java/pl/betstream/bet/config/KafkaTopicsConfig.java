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
 * topics; one replica because the local broker is a single node. It also creates the dead-letter
 * topics ({@code <topic>.DLT}) of every topic it consumes; another service declaring the same one is harmless.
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

    @Bean
    NewTopic matchEventsDeadLetterTopic() {
        return deadLetter(Topics.MATCH_EVENTS);
    }

    @Bean
    NewTopic oddsUpdatedDeadLetterTopic() {
        return deadLetter(Topics.ODDS_UPDATED);
    }

    @Bean
    NewTopic fundsReservedDeadLetterTopic() {
        return deadLetter(Topics.WALLET_FUNDS_RESERVED);
    }

    @Bean
    NewTopic fundsRejectedDeadLetterTopic() {
        return deadLetter(Topics.WALLET_FUNDS_REJECTED);
    }

    @Bean
    NewTopic betSettledDeadLetterTopic() {
        return deadLetter(Topics.BET_SETTLED);
    }

    private static NewTopic deadLetter(String topic) {
        return TopicBuilder.name(KafkaConsumerConfig.deadLetterTopic(topic)).partitions(PARTITIONS).replicas(REPLICAS)
                .build();
    }
}
