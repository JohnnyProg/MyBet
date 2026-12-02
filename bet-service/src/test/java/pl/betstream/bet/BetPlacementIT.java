package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetPlacedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.bet.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;

/**
 * End to end against Kafka, PostgreSQL and Redis: matches and odds arrive through Kafka like in
 * production, bets are placed through the REST API, and the results are checked in the database.
 * The rate limit is raised to {@value #LIMIT} so 10 concurrent requests of one user fit in it.
 */
@SpringBootTest(properties = "betstream.bets.rate-limit.per-second=" + BetPlacementIT.LIMIT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class BetPlacementIT {

    static final int LIMIT = 10;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Instant KICKOFF = Instant.parse("2026-12-02T15:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaContainer kafkaContainer;

    @MockitoSpyBean
    private SpringDataOutboxRepository outboxRepository;

    // --- Catalog and odds fed through Kafka ---

    private void matchEvent(UUID matchId, MatchEventType type, String result) throws Exception {
        kafka.send(Topics.MATCH_EVENTS, matchId.toString(), EventJson.write(new MatchEvent(UUID.randomUUID(),
                matchId, type, "Lions", "Tigers", KICKOFF, result, Instant.now()))).get();
    }

    private void odds(UUID matchId, long version, String home) throws Exception {
        kafka.send(Topics.ODDS_UPDATED, matchId.toString(), EventJson.write(new OddsUpdatedEvent(UUID.randomUUID(),
                matchId, "1X2", Map.of("1", new BigDecimal(home), "X", new BigDecimal("3.40"),
                        "2", new BigDecimal("3.00")), version, Instant.now()))).get();
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(jsonPath("$.version").value(version)));
    }

    private void awaitStatus(UUID matchId, String status) {
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value(status)));
    }

    /** A STARTED match with odds 1: 2.10 at version 1. */
    private UUID openMatch() throws Exception {
        UUID matchId = UUID.randomUUID();
        matchEvent(matchId, MatchEventType.STARTED, null);
        awaitStatus(matchId, "STARTED");
        odds(matchId, 1, "2.10");
        return matchId;
    }

    // --- Requests ---

    private static String body(UUID matchId, String stake, String expectedOdds) {
        return """
                {"matchId":"%s","selection":"1","stake":%s,"expectedOdds":%s}"""
                .formatted(matchId, stake, expectedOdds);
    }

    private MockHttpServletResponse place(UUID user, String key, String body) throws Exception {
        return mvc.perform(post("/bets")
                        .header("X-User-Id", user.toString())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn().getResponse();
    }

    private static String betId(MockHttpServletResponse response) throws Exception {
        return JsonPath.read(response.getContentAsString(), "$.betId");
    }

    private int bets(String where, Object... args) {
        return jdbc.queryForObject("SELECT count(*) FROM bets WHERE " + where, Integer.class, args);
    }

    private int outboxRecords(String betId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ?::uuid", Integer.class, betId);
    }

    /** Waits for the start of a new second, so a burst of requests falls into one rate-limit window. */
    private static void awaitFreshSecond() throws InterruptedException {
        long millis = Instant.now().toEpochMilli() % 1000;
        Thread.sleep(1000 - millis + 20);
    }

    // --- Idempotency ---

    @Test
    void sameKeyTwiceStoresOneBetAndOneOutboxRecord() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        MockHttpServletResponse first = place(user, key, body(matchId, "50", "2.10"));
        MockHttpServletResponse second = place(user, key, body(matchId, "50.00", "2.1"));

        assertThat(first.getStatus()).isEqualTo(202);
        assertThat(second.getStatus()).isEqualTo(202);
        assertThat(betId(second)).isEqualTo(betId(first));
        assertThat(second.getContentAsString()).isEqualTo(first.getContentAsString());
        assertThat(second.getHeader("Location")).isEqualTo("/bets/" + betId(first));
        assertThat(bets("user_id = ?", user)).isEqualTo(1);
        assertThat(outboxRecords(betId(first))).isEqualTo(1);
    }

    @Test
    void tenConcurrentRequestsWithOneKeyStoreOneBet() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        awaitFreshSecond();

        List<MockHttpServletResponse> responses = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return place(user, key, body(matchId, "50", "2.10"));
                }));
            }
            start.countDown();
            for (Future<MockHttpServletResponse> future : futures) {
                responses.add(future.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(bets("user_id = ?", user)).isEqualTo(1);
        String betId = jdbc.queryForObject("SELECT id::text FROM bets WHERE user_id = ?", String.class, user);
        assertThat(outboxRecords(betId)).isEqualTo(1);
        assertThat(responses).filteredOn(r -> r.getStatus() == 202).isNotEmpty();
        for (MockHttpServletResponse response : responses) {
            if (response.getStatus() == 202) {
                assertThat(betId(response)).isEqualTo(betId);
            } else {
                assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(409);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.reason"))
                        .isEqualTo("REQUEST_IN_PROGRESS");
            }
        }
    }

    // --- Atomicity ---

    @Test
    void failingOutboxWriteStoresNoBet() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        doThrow(new DataAccessResourceFailureException("outbox unavailable")).when(outboxRepository).save(any());

        MockHttpServletResponse response = place(user, UUID.randomUUID().toString(), body(matchId, "50", "2.10"));

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(bets("user_id = ?", user)).isZero();
        assertThat(bets("match_id = ?", matchId)).isZero();
    }

    // --- Match and odds checks with the real catalog and cache ---

    @Test
    void finishedMatchIs409() throws Exception {
        UUID matchId = openMatch();
        matchEvent(matchId, MatchEventType.FINISHED, "1");
        awaitStatus(matchId, "FINISHED");
        UUID user = UUID.randomUUID();

        mvc.perform(post("/bets").header("X-User-Id", user.toString())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body(matchId, "50", "2.10")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("MATCH_FINISHED"));
        assertThat(bets("user_id = ?", user)).isZero();
    }

    @Test
    void changedOddsIs409AndRetryWithSameKeyAtNewOddsSucceeds() throws Exception {
        UUID matchId = openMatch();
        odds(matchId, 2, "2.30");
        UUID user = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        mvc.perform(post("/bets").header("X-User-Id", user.toString()).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content(body(matchId, "50", "2.10")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("ODDS_CHANGED"))
                .andExpect(jsonPath("$.currentOdds['1']").value(2.30))
                .andExpect(jsonPath("$.version").value(2));
        assertThat(bets("user_id = ?", user)).isZero();

        MockHttpServletResponse retry = place(user, key, body(matchId, "50", "2.30"));
        assertThat(retry.getStatus()).isEqualTo(202);
        assertThat(jdbc.queryForObject("SELECT odds FROM bets WHERE user_id = ?", BigDecimal.class, user))
                .isEqualByComparingTo("2.30");
    }

    @Test
    void unknownMatchIs404() throws Exception {
        MockHttpServletResponse response = place(UUID.randomUUID(), UUID.randomUUID().toString(),
                body(UUID.randomUUID(), "50", "2.10"));

        assertThat(response.getStatus()).isEqualTo(404);
    }

    // --- Rate limit ---

    @Test
    void requestOverTheLimitIs429() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        awaitFreshSecond();

        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i <= LIMIT; i++) {
            statuses.add(place(user, UUID.randomUUID().toString(), body(matchId, "10", "2.10")).getStatus());
        }
        MockHttpServletResponse otherUser = place(UUID.randomUUID(), UUID.randomUUID().toString(),
                body(matchId, "10", "2.10"));

        assertThat(statuses).filteredOn(s -> s == 202).hasSize(LIMIT);
        assertThat(statuses).filteredOn(s -> s == 429).hasSize(1);
        assertThat(statuses.get(LIMIT)).isEqualTo(429);
        assertThat(bets("user_id = ?", user)).isEqualTo(LIMIT);
        assertThat(otherUser.getStatus()).isEqualTo(202);

        mvc.perform(post("/bets").header("X-User-Id", user.toString())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body(matchId, "10", "2.10")))
                .andExpect(status().isTooManyRequests())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Retry-After", "1"));
    }

    // --- Reading bets ---

    @Test
    void placedBetsCanBeRead() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        String older = betId(place(user, UUID.randomUUID().toString(), body(matchId, "50", "2.10")));
        String newer = betId(place(user, UUID.randomUUID().toString(), body(matchId, "12.5", "2.10")));

        mvc.perform(get("/bets/{id}", older))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(older))
                .andExpect(jsonPath("$.userId").value(user.toString()))
                .andExpect(jsonPath("$.matchId").value(matchId.toString()))
                .andExpect(jsonPath("$.selection").value("1"))
                .andExpect(jsonPath("$.stake").value(50.00))
                .andExpect(jsonPath("$.odds").value(2.10))
                .andExpect(jsonPath("$.status").value("PENDING"));

        mvc.perform(get("/users/{id}/bets", user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(newer))
                .andExpect(jsonPath("$[0].stake").value(12.50))
                .andExpect(jsonPath("$[1].id").value(older));

        mvc.perform(get("/bets/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }

    // --- Outbox relay ---

    @Test
    void acceptedBetReachesKafkaKeyedByBetId() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        String betId = betId(place(user, UUID.randomUUID().toString(), body(matchId, "50", "2.10")));

        ConsumerRecord<String, String> message = awaitMessage(betId);

        BetPlacedEvent event = EventJson.read(message.value(), BetPlacedEvent.class);
        assertThat(event.betId()).hasToString(betId);
        assertThat(event.userId()).isEqualTo(user);
        assertThat(event.matchId()).isEqualTo(matchId);
        assertThat(event.selection()).isEqualTo("1");
        assertThat(event.stake()).isEqualTo(new BigDecimal("50.00"));
        assertThat(event.odds()).isEqualTo(new BigDecimal("2.10"));

        String createdAt = JsonPath.read(mvc.perform(get("/bets/{id}", betId)).andReturn().getResponse()
                .getContentAsString(), "$.createdAt");
        assertThat(event.occurredAt()).as("event time = stored bet time").isEqualTo(Instant.parse(createdAt));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox WHERE aggregate_id = ?::uuid", betId);
        assertThat(row.get("id")).isEqualTo(event.eventId());
        assertThat(row.get("payload")).isEqualTo(message.value());
        await().atMost(TIMEOUT).untilAsserted(() -> {
            Map<String, Object> sent = jdbc.queryForMap(
                    "SELECT status, sent_at FROM outbox WHERE aggregate_id = ?::uuid", betId);
            assertThat(sent.get("status")).isEqualTo("SENT");
            assertThat(sent.get("sent_at")).isNotNull();
        });
    }

    /** Reads bet.placed from the beginning until the message keyed by {@code betId} arrives. */
    private ConsumerRecord<String, String> awaitMessage(String betId) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "bet-placement-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(Topics.BET_PLACED));
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            await().atMost(TIMEOUT).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (betId.equals(record.key())) {
                        found.add(record);
                    }
                });
                return !found.isEmpty();
            });
            return found.get(0);
        }
    }
}
