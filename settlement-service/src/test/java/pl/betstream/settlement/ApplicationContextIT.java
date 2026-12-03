package pl.betstream.settlement;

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

/** The full application context against Kafka and PostgreSQL started by Testcontainers. */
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
    void betSettledTopicIsCreatedWithThreePartitions() {
        Map<String, TopicDescription> topics = kafkaAdmin.describeTopics("bet.settled");

        assertThat(topics).containsOnlyKeys("bet.settled");
        assertThat(topics.get("bet.settled").partitions()).hasSize(3);
    }

    @Test
    void deadLetterTopicsOfConsumedTopicsAreCreated() {
        assertThat(kafkaAdmin.describeTopics("bet.accepted.DLT", "match.events.DLT"))
                .containsOnlyKeys("bet.accepted.DLT", "match.events.DLT");
    }

    @Test
    void producerWaitsForAllReplicasAndIsIdempotent() {
        assertThat(producerFactory.getConfigurationProperties())
                .containsEntry("acks", "all")
                .containsEntry("enable.idempotence", true)
                .containsEntry("delivery.timeout.ms", 5_000);
    }

    @Test
    void contextStartsAndReportsHealthUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
