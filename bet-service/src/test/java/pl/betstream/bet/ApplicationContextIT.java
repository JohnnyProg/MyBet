package pl.betstream.bet;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.apache.kafka.clients.admin.TopicDescription;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.web.servlet.MockMvc;

/** The full application context against Kafka, PostgreSQL and Redis started by Testcontainers. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApplicationContextIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaAdmin kafkaAdmin;

    @Autowired
    private ProducerFactory<?, ?> producerFactory;

    @Test
    void producerWaitsForAllReplicasAndIsIdempotent() {
        assertThat(producerFactory.getConfigurationProperties())
                .containsEntry("acks", "all")
                .containsEntry("enable.idempotence", true)
                .containsEntry("delivery.timeout.ms", 5_000);
    }

    @Test
    void betPlacedTopicIsCreatedWithThreePartitions() {
        Map<String, TopicDescription> topics = kafkaAdmin.describeTopics("bet.placed");

        assertThat(topics).containsKey("bet.placed");
        assertThat(topics.get("bet.placed").partitions()).hasSize(3);
    }

    @Test
    void contextStartsAndReportsHealthUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void apiDocsDescribeBothEndpointsIncludingErrors() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/matches'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/matches/{id}/odds'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/matches/{id}/odds'].get.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/matches/{id}/odds'].get.responses['404'].content['application/problem+json']")
                        .exists())
                .andExpect(jsonPath("$.paths['/matches/{id}/odds'].get.responses['400']").exists());
    }

    @Test
    void swaggerUiIsServed() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
    }
}
