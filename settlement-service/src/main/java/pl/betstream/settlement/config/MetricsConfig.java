package pl.betstream.settlement.config;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Micrometer settings shared by all meters (Stage 7, service-metrics spec "Scraping is cheap and safe").
 *
 * <p>Kafka measures {@code rebalance-latency-total} with the wall clock, so a clock step during a
 * rebalance (e.g. WSL2 resyncing with the host) can leave it permanently negative. Prometheus rejects a
 * negative counter and the whole scrape then fails with 500, so this one cumulative counter is dropped;
 * the rebalance latency {@code avg}/{@code max} gauges stay.
 */
@Configuration
public class MetricsConfig {

    static final String KAFKA_REBALANCE_LATENCY_TOTAL = "kafka.consumer.coordinator.rebalance.latency.total";

    @Bean
    MeterFilter denyWallClockKafkaCounters() {
        return MeterFilter.denyNameStartsWith(KAFKA_REBALANCE_LATENCY_TOTAL);
    }
}
