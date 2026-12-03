package pl.betstream.settlement.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MetricsConfigTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    MetricsConfigTest() {
        registry.config().meterFilter(new MetricsConfig().denyWallClockKafkaCounters());
    }

    @Test
    void dropsKafkaRebalanceLatencyTotal() {
        FunctionCounter.builder(MetricsConfig.KAFKA_REBALANCE_LATENCY_TOTAL, this, x -> -291.0).register(registry);

        assertThat(registry.find(MetricsConfig.KAFKA_REBALANCE_LATENCY_TOTAL).meter()).isNull();
    }

    @Test
    void keepsOtherKafkaMeters() {
        FunctionCounter.builder("kafka.consumer.coordinator.rebalance.total", this, x -> 1.0).register(registry);
        FunctionCounter.builder("kafka.consumer.coordinator.rebalance.latency.max", this, x -> 1.0).register(registry);

        assertThat(registry.find("kafka.consumer.coordinator.rebalance.total").meter()).isNotNull();
        assertThat(registry.find("kafka.consumer.coordinator.rebalance.latency.max").meter()).isNotNull();
    }
}
