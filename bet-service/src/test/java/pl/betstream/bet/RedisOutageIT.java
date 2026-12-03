package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;

/**
 * Stage 6 (specs bet-placement and live-odds, docs/DESIGN_DECISIONS.md): with Redis unreachable bet-service
 * fails closed. {@code POST /bets} and {@code GET /matches/{id}/odds} answer 503 with {@code Retry-After}
 * within the Redis timeout, no bet is stored, and once Redis is back bets are accepted again without a
 * restart. The Redis container is paused, which keeps its mapped port; the context is discarded afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RedisOutageIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /** Comfortably above {@code spring.data.redis.timeout} (2s), far below Lettuce's default minute. */
    private static final long FAIL_FAST_MS = 5_000;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private GenericContainer<?> redisContainer;

    private UUID openMatch() throws Exception {
        UUID matchId = UUID.randomUUID();
        kafka.send(Topics.MATCH_EVENTS, matchId.toString(), EventJson.write(new MatchEvent(UUID.randomUUID(),
                matchId, MatchEventType.STARTED, "Lions", "Tigers", Instant.now(), null, Instant.now()))).get();
        kafka.send(Topics.ODDS_UPDATED, matchId.toString(), EventJson.write(new OddsUpdatedEvent(UUID.randomUUID(),
                matchId, "1X2", Map.of("1", new BigDecimal("2.10"), "X", new BigDecimal("3.40"),
                        "2", new BigDecimal("3.00")), 1, Instant.now()))).get();
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("STARTED")));
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(jsonPath("$.version").value(1)));
        return matchId;
    }

    private MockHttpServletResponse place(UUID matchId, String key) throws Exception {
        return mvc.perform(post("/bets")
                        .header("X-User-Id", UUID.randomUUID().toString())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}"""
                                .formatted(matchId)))
                .andReturn().getResponse();
    }

    private int storedBets(UUID matchId) {
        return jdbc.queryForObject("SELECT count(*) FROM bets WHERE match_id = ?", Integer.class, matchId);
    }

    @Test
    void redisOutageFailsClosedFastAndRecoversWithoutRestart() throws Exception {
        UUID matchId = openMatch();
        String key = UUID.randomUUID().toString();
        redisContainer.getDockerClient().pauseContainerCmd(redisContainer.getContainerId()).exec();
        try {
            long started = System.currentTimeMillis();
            MockHttpServletResponse bet = place(matchId, key);
            long tookMs = System.currentTimeMillis() - started;

            assertThat(bet.getStatus()).as(bet.getContentAsString()).isEqualTo(503);
            assertThat(bet.getHeader("Retry-After")).isEqualTo("1");
            assertThat(bet.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            assertThat(tookMs).as("refused fast, not after Lettuce's default minute").isLessThan(FAIL_FAST_MS);
            assertThat(storedBets(matchId)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox o JOIN bets b ON b.id = o.aggregate_id "
                    + "WHERE b.match_id = ?", Integer.class, matchId)).isZero();

            started = System.currentTimeMillis();
            MockHttpServletResponse odds = mvc.perform(get("/matches/{id}/odds", matchId)).andReturn().getResponse();
            assertThat(odds.getStatus()).isEqualTo(503);
            assertThat(odds.getHeader("Retry-After")).isEqualTo("1");
            assertThat(System.currentTimeMillis() - started).isLessThan(FAIL_FAST_MS);
        } finally {
            redisContainer.getDockerClient().unpauseContainerCmd(redisContainer.getContainerId()).exec();
        }

        // Same key: the refused request can be retried once Redis is back.
        await().atMost(TIMEOUT).until(() -> place(matchId, key).getStatus() == 202);
        assertThat(storedBets(matchId)).isEqualTo(1);
    }
}
