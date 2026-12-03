package pl.betstream.settlement.config;

import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.kafka.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The producer used by the outbox relay, with the same settings as wallet-service's. Customizes
 * Spring Boot's producer factory, so the bootstrap servers still come from {@code spring.kafka.*}
 * or the service connection.
 *
 * <ul>
 *   <li>String key and value: the payload is the JSON stored in the outbox, published unchanged;</li>
 *   <li>{@code acks=all} and idempotence: a record is acknowledged only once all in-sync replicas
 *       have it, and producer retries never duplicate or reorder it;</li>
 *   <li>short timeouts: with no broker a send fails within ~5 s instead of blocking the relay
 *       thread for the default minute.</li>
 * </ul>
 */
@Configuration
public class KafkaProducerConfig {

    static final Map<String, Object> PRODUCER_SETTINGS = Map.of(
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
            ProducerConfig.ACKS_CONFIG, "all",
            ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
            ProducerConfig.MAX_BLOCK_MS_CONFIG, 2_000,
            ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 3_000,
            ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 5_000);

    @Bean
    DefaultKafkaProducerFactoryCustomizer outboxProducerSettings() {
        return factory -> factory.updateConfigs(PRODUCER_SETTINGS);
    }
}
