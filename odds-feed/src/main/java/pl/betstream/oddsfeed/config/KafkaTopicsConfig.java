package pl.betstream.oddsfeed.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import pl.betstream.events.Topics;

/**
 * odds-feed owns its topics: Spring's {@code KafkaAdmin} creates them on startup if missing and
 * leaves existing ones unchanged. The broker never auto-creates topics. Three partitions make the
 * per-match key ordering meaningful; one replica because the local broker is a single node.
 */
@Configuration
public class KafkaTopicsConfig {

    static final int PARTITIONS = 3;
    static final int REPLICAS = 1;

    @Bean
    NewTopic matchEventsTopic() {
        return TopicBuilder.name(Topics.MATCH_EVENTS).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    NewTopic oddsUpdatedTopic() {
        return TopicBuilder.name(Topics.ODDS_UPDATED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
