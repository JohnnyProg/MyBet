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
    void betAcceptedTopicIsCreatedWithThreePartitions() {
        Map<String, TopicDescription> topics = kafkaAdmin.describeTopics("bet.accepted");

        assertThat(topics).containsKey("bet.accepted");
        assertThat(topics.get("bet.accepted").partitions()).hasSize(3);
    }

    @Test
    void deadLetterTopicsOfConsumedTopicsAreCreated() {
        String[] names = {"match.events.DLT", "odds.updated.DLT", "wallet.funds-reserved.DLT",
                "wallet.funds-rejected.DLT", "bet.settled.DLT"};

        assertThat(kafkaAdmin.describeTopics(names)).containsOnlyKeys(names);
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
    void apiDocsDescribeTheLeaderboard() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/leaderboard'].get.parameters[0].name").value("limit"))
                .andExpect(jsonPath("$.paths['/leaderboard'].get.parameters[0].schema.minimum").value(1))
                .andExpect(jsonPath("$.paths['/leaderboard'].get.parameters[0].schema.maximum").value(100))
                .andExpect(jsonPath("$.paths['/leaderboard'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/leaderboard'].get.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/leaderboard'].get.responses['503']").exists());
    }

    @Test
    void apiDocsDescribeTheBetEndpoints() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/bets'].post.parameters[?(@.in == 'header')].name",
                        org.hamcrest.Matchers.containsInAnyOrder("X-User-Id", "Idempotency-Key")))
                .andExpect(jsonPath("$.paths['/bets'].post.requestBody.content['application/json'].schema['$ref']")
                        .value(org.hamcrest.Matchers.endsWith("PlaceBetRequest")))
                .andExpect(jsonPath("$.paths['/bets'].post.responses['202']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['422']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['429']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['429'].headers['Retry-After']").exists())
                .andExpect(jsonPath("$.paths['/bets'].post.responses['503']").exists())
                .andExpect(jsonPath("$.paths['/bets/{id}'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/bets/{id}'].get.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/bets/{id}'].get.responses['404']").exists())
                .andExpect(jsonPath("$.paths['/users/{id}/bets'].get.responses['200']").exists())
                .andExpect(jsonPath("$.paths['/users/{id}/bets'].get.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/bets/stream'].get.responses['200'].content['text/event-stream']")
                        .exists())
                .andExpect(jsonPath("$.paths['/bets/stream'].get.responses['400']").exists())
                .andExpect(jsonPath("$.paths['/bets/stream'].get.parameters[0].name").value("userId"))
                .andExpect(jsonPath("$.paths['/bets/stream'].get.parameters[0].in").value("query"))
                .andExpect(jsonPath("$.paths['/bets/stream'].get.parameters[0].required").value(false));
    }

    @Test
    void swaggerUiIsServed() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
    }
}
