package pl.betstream.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.kafka.clients.admin.TopicDescription;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.web.servlet.MockMvc;

/** The full application context against Kafka, PostgreSQL and Redis started by Testcontainers. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApplicationContextIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaAdmin kafkaAdmin;

    @Autowired
    private ProducerFactory<?, ?> producerFactory;

    @Test
    void fundsTopicsAreCreatedWithThreePartitions() {
        Map<String, TopicDescription> topics =
                kafkaAdmin.describeTopics("wallet.funds-reserved", "wallet.funds-rejected");

        assertThat(topics).containsOnlyKeys("wallet.funds-reserved", "wallet.funds-rejected");
        assertThat(topics.values()).allSatisfy(topic -> assertThat(topic.partitions()).hasSize(3));
    }

    @Test
    void deadLetterTopicsOfConsumedTopicsAreCreated() {
        Map<String, TopicDescription> topics = kafkaAdmin.describeTopics("bet.placed.DLT", "bet.settled.DLT");

        assertThat(topics).containsOnlyKeys("bet.placed.DLT", "bet.settled.DLT");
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

    // --- Deposits against real PostgreSQL and Redis ---

    @Test
    void depositReplayAndRead() throws Exception {
        UUID user = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        String first = mockMvc.perform(post("/wallets/" + user + "/deposits")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":100}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/wallets/" + user))
                .andExpect(jsonPath("$.amount").value(100.00))
                .andReturn().getResponse().getContentAsString();
        String replay = mockMvc.perform(post("/wallets/" + user + "/deposits")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":100.00}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat(replay).isEqualTo(first);
        mockMvc.perform(get("/wallets/" + user))
                .andExpect(status().isOk())
                .andExpect(content().string("""
                        {"userId":"%s","available":100.00,"reserved":0.00}""".formatted(user)));
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM transactions WHERE wallet_id = ? AND type = 'DEPOSIT' AND bet_id IS NULL",
                Integer.class, user)).isEqualTo(1);
    }

    @Test
    void keyReusedForAnotherAmountIs422AndCreditsNothing() throws Exception {
        UUID user = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        mockMvc.perform(post("/wallets/" + user + "/deposits").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":100}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/wallets/" + user + "/deposits").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":200}"))
                .andExpect(status().isUnprocessableEntity());

        mockMvc.perform(get("/wallets/" + user)).andExpect(jsonPath("$.available").value(100.00));
    }

    @Test
    void unknownWalletIs404() throws Exception {
        mockMvc.perform(get("/wallets/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }

    /**
     * Spec "Lost update prevented" (and "Two first deposits at once"): 10 concurrent deposits of 10
     * with different keys into a wallet that does not exist yet, each 409 retried with its key.
     */
    @Test
    void concurrentDepositsAreNeverLost() throws Exception {
        UUID user = UUID.randomUUID();
        int deposits = 10;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(deposits);
        List<Future<Integer>> conflicts = new ArrayList<>();
        try {
            for (int i = 0; i < deposits; i++) {
                String key = UUID.randomUUID().toString();
                conflicts.add(pool.submit(() -> {
                    start.await();
                    return depositRetryingConflicts(user, key, "10");
                }));
            }
            start.countDown();
            for (Future<Integer> future : conflicts) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        ResponseEntity<String> wallet = http.getForEntity("/wallets/" + user, String.class);
        assertThat(wallet.getBody()).isEqualTo("""
                {"userId":"%s","available":100.00,"reserved":0.00}""".formatted(user));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM wallets WHERE user_id = ?", Integer.class, user))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE wallet_id = ? AND type = 'DEPOSIT'",
                Integer.class, user)).isEqualTo(deposits);
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM transactions WHERE wallet_id = ?",
                BigDecimal.class, user)).isEqualByComparingTo("100");
    }

    /** Stage 6: conflicts are retried by wallet-service itself, so concurrent deposits all succeed at once. */
    @Test
    void concurrentDepositsAreRetriedServerSide() throws Exception {
        UUID user = UUID.randomUUID();
        depositRetryingConflicts(user, UUID.randomUUID().toString(), "1");
        int deposits = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(deposits);
        List<Future<Integer>> attempts = new ArrayList<>();
        try {
            for (int i = 0; i < deposits; i++) {
                String key = UUID.randomUUID().toString();
                attempts.add(pool.submit(() -> {
                    start.await();
                    return depositRetryingConflicts(user, key, "10");
                }));
            }
            start.countDown();
            for (Future<Integer> future : attempts) {
                assertThat(future.get()).as("409 answers").isZero();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(http.getForEntity("/wallets/" + user, String.class).getBody()).isEqualTo("""
                {"userId":"%s","available":51.00,"reserved":0.00}""".formatted(user));
    }

    /** Deposits with the key until it is credited; returns how many 409s it took. */
    private int depositRetryingConflicts(UUID user, String key, String amount) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", key);
        HttpEntity<String> request = new HttpEntity<>("{\"amount\":" + amount + "}", headers);
        for (int attempt = 0; attempt < 100; attempt++) {
            ResponseEntity<String> response =
                    http.postForEntity("/wallets/" + user + "/deposits", request, String.class);
            if (response.getStatusCode().value() == 201) {
                return attempt;
            }
            assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(409);
        }
        throw new AssertionError("deposit with key " + key + " still conflicting after 100 attempts");
    }

    // --- OpenAPI ---

    @Test
    void apiDocsDescribeBothEndpoints() throws Exception {
        String deposits = "$.paths['/wallets/{userId}/deposits'].post";
        String wallet = "$.paths['/wallets/{userId}'].get";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(deposits + ".parameters[?(@.in == 'header')].name",
                        containsInAnyOrder("Idempotency-Key")))
                .andExpect(jsonPath(deposits + ".parameters[?(@.in == 'path')].name", containsInAnyOrder("userId")))
                .andExpect(jsonPath(deposits + ".requestBody.content['application/json'].schema['$ref']")
                        .value(org.hamcrest.Matchers.endsWith("DepositRequest")))
                .andExpect(jsonPath(deposits + ".responses['201'].headers['Location']").exists())
                .andExpect(jsonPath(deposits + ".responses['400']").exists())
                .andExpect(jsonPath(deposits + ".responses['409']").exists())
                .andExpect(jsonPath(deposits + ".responses['422']").exists())
                .andExpect(jsonPath(deposits + ".responses['503']").exists())
                .andExpect(jsonPath(deposits + ".responses['503'].content['application/problem+json']").exists())
                .andExpect(jsonPath(wallet + ".responses['200']").exists())
                .andExpect(jsonPath(wallet + ".responses['400']").exists())
                .andExpect(jsonPath(wallet + ".responses['404']").exists());
    }
}
