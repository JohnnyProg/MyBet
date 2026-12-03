package pl.betstream.wallet.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import pl.betstream.events.Topics;

/**
 * wallet-service owns the topics it produces: Spring's {@code KafkaAdmin} creates
 * {@code wallet.funds-reserved} and {@code wallet.funds-rejected} on startup if missing and leaves
 * existing ones unchanged. Three partitions like the other topics; one replica because the local
 * broker is a single node.
 */
@Configuration
public class KafkaTopicsConfig {

    static final int PARTITIONS = 3;
    static final int REPLICAS = 1;

    @Bean
    NewTopic walletFundsReservedTopic() {
        return TopicBuilder.name(Topics.WALLET_FUNDS_RESERVED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }

    @Bean
    NewTopic walletFundsRejectedTopic() {
        return TopicBuilder.name(Topics.WALLET_FUNDS_REJECTED).partitions(PARTITIONS).replicas(REPLICAS).build();
    }
}
