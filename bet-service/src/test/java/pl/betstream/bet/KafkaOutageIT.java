package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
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
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;

/**
 * Stage 6 (spec outbox-relay "Broker outage does not lose events"): a bet placed while Kafka is
 * unreachable is stored with its outbox record and delivered on {@code bet.placed} once Kafka is back,
 * without restarting bet-service. The broker container is paused ({@code docker pause}), which keeps its
 * mapped port, so it acts like a network outage. The context is discarded afterwards, so no other test
 * class gets a broker that was paused.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class KafkaOutageIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Duration RECOVERY = Duration.ofSeconds(60);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaContainer kafkaContainer;

    /** A STARTED match with odds 1: 2.10, fed through Kafka while it is up. */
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

    private MockHttpServletResponse place(UUID matchId) throws Exception {
        return mvc.perform(post("/bets")
                        .header("X-User-Id", UUID.randomUUID().toString())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}"""
                                .formatted(matchId)))
                .andReturn().getResponse();
    }

    private String outboxStatus(String betId) {
        return jdbc.queryForObject("SELECT status FROM outbox WHERE aggregate_id = ?::uuid AND topic = ?",
                String.class, betId, Topics.BET_PLACED);
    }

    private void pauseKafka() {
        kafkaContainer.getDockerClient().pauseContainerCmd(kafkaContainer.getContainerId()).exec();
    }

    private void unpauseKafka() {
        kafkaContainer.getDockerClient().unpauseContainerCmd(kafkaContainer.getContainerId()).exec();
    }

    @Test
    void betPlacedDuringAKafkaOutageIsDeliveredOnceKafkaRecovers() throws Exception {
        UUID matchId = openMatch();
        String betId;
        pauseKafka();
        try {
            MockHttpServletResponse response = place(matchId);

            assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(202);
            betId = JsonPath.read(response.getContentAsString(), "$.betId");
            assertThat(jdbc.queryForObject("SELECT status FROM bets WHERE id = ?::uuid", String.class, betId))
                    .isEqualTo("PENDING");
            // Several relay runs fail while the broker is away; the record stays pending.
            Thread.sleep(3_000);
            assertThat(outboxStatus(betId)).isEqualTo("PENDING");
        } finally {
            unpauseKafka();
        }

        ConsumerRecord<String, String> message = DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(),
                Topics.BET_PLACED, betId, RECOVERY);
        assertThat(EventJson.read(message.value(), BetPlacedEvent.class).betId()).hasToString(betId);
        await().atMost(RECOVERY).until(() -> "SENT".equals(outboxStatus(betId)));
    }
}
