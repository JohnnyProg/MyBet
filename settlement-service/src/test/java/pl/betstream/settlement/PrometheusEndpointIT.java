package pl.betstream.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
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

    @Autowired
    private MockMvc mockMvc;

    @Test
    void exposesMetricsInPrometheusFormatTaggedWithTheApplication() throws Exception {
        assertThat(scrape()).contains("application=\"settlement-service\"");
    }

    @Test
    void exposesHttpLatencyHistogramPerEndpoint() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());

        assertThat(scrape()).containsPattern("http_server_requests_seconds_bucket\\{[^}]*uri=\"/actuator/health\"");
    }

    private String scrape() throws Exception {
        return mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }
}
