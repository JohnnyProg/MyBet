package pl.betstream.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * settlement-service's metrics endpoint (service-metrics spec), with metrics and tracing enabled as in
 * production ({@link AutoConfigureObservability}) but no span export, so no collector is needed.
 */
@SpringBootTest(properties = "management.otlp.tracing.export.enabled=false")
@AutoConfigureMockMvc
@AutoConfigureObservability
@Import(TestcontainersConfiguration.class)
class PrometheusEndpointIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Test
    void exposesMetricsInPrometheusFormatTaggedWithTheApplication() throws Exception {
        assertThat(scrape()).contains("application=\"settlement-service\"");
    }

    @Test
    void exposesHttpLatencyHistogramPerEndpoint() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

        assertThat(scrape()).containsPattern("http_server_requests_seconds_bucket\\{[^}]*uri=\"/actuator/health\"");
    }

    @Test
    void unreadableMessageIsCountedAsDeadLetteredForItsTopic() throws Exception {
        double before = value("betstream_kafka_dlt_published_total", "topic=\"bet.accepted\"");

        kafka.send("bet.accepted", "garbage-" + UUID.randomUUID(), "not-json").get();

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(
                value("betstream_kafka_dlt_published_total", "topic=\"bet.accepted\"")).isEqualTo(before + 1));
    }

    @Test
    void exposesPendingOutboxRecordsOnceCounted() throws Exception {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(value("betstream_outbox_pending", "")).isNotNaN());
    }

    /**
     * Micrometer looks for new Kafka client metrics (per-partition lag) every 60 s, hence the long wait. Kafka
     * may label the topic with dots replaced by underscores ({@code match_events}), so any topic label counts.
     */
    @Test
    void exposesKafkaConsumerLagPerTopic() throws Exception {
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> assertThat(scrape())
                .containsPattern("kafka_consumer_fetch_manager_records_lag\\{[^}]*topic=\""));
    }

    /** The value of the first series of {@code name} whose labels contain {@code label}. */
    private double value(String name, String label) throws Exception {
        Matcher series = Pattern.compile("(?m)^" + Pattern.quote(name) + "\\{([^}]*)\\} (\\S+)$").matcher(scrape());
        while (series.find()) {
            if (series.group(1).contains(label)) {
                return Double.parseDouble(series.group(2));
            }
        }
        throw new AssertionError("no series " + name + " with " + label);
    }

    private String scrape() throws Exception {
        return mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }
}
