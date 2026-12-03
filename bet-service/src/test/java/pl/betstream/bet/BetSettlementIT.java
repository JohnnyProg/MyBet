package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.bet.adapters.outbound.redis.RedisLeaderboard;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;

/**
 * bet-service's side of settlement against Kafka, PostgreSQL and Redis (Stage 5 design D12). The
 * test plays wallet-service and settlement-service: it drives a bet to {@code ACCEPTED} through
 * {@code wallet.funds-reserved}, then publishes {@code bet.settled}, and checks REST, the live
 * stream (over real HTTP) and the leaderboard. Covers specs bet-outcome and leaderboard.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class BetSettlementIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Instant KICKOFF = Instant.parse("2026-12-03T15:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String GROUP = "bet-service";

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private RedisLeaderboard leaderboard;

    /** A bet of 50.00 at 2.10 on outcome 1. */
    private record PlacedBet(UUID betId, UUID userId, UUID matchId) {
    }

    // --- Driving a bet to ACCEPTED (playing odds-feed and wallet-service) ---

    private UUID openMatch() throws Exception {
        UUID matchId = UUID.randomUUID();
        kafka.send(Topics.MATCH_EVENTS, matchId.toString(), EventJson.write(new MatchEvent(UUID.randomUUID(),
                matchId, MatchEventType.STARTED, "Lions", "Tigers", KICKOFF, null, Instant.now()))).get();
        kafka.send(Topics.ODDS_UPDATED, matchId.toString(), EventJson.write(new OddsUpdatedEvent(UUID.randomUUID(),
                matchId, "1X2", Map.of("1", new BigDecimal("2.10"), "X", new BigDecimal("3.40"),
                        "2", new BigDecimal("3.00")), 1, Instant.now()))).get();
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(status().isOk()));
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("STARTED")));
        return matchId;
    }

    private PlacedBet pendingBet(UUID user) throws Exception {
        UUID matchId = openMatch();
        MockHttpServletResponse response = mvc.perform(post("/bets")
                        .header("X-User-Id", user.toString())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}""".formatted(matchId)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse();
        return new PlacedBet(UUID.fromString(JsonPath.read(response.getContentAsString(), "$.betId")), user, matchId);
    }

    private PlacedBet acceptedBet(UUID user) throws Exception {
        PlacedBet bet = pendingBet(user);
        kafka.send(Topics.WALLET_FUNDS_RESERVED, bet.betId().toString(), EventJson.write(new WalletFundsReservedEvent(
                UUID.randomUUID(), bet.betId(), user, new BigDecimal("50.00"), Instant.now()))).get();
        awaitBetStatus(bet.betId(), "ACCEPTED");
        return bet;
    }

    // --- Playing settlement-service ---

    private static BetSettledEvent settled(PlacedBet bet, BetOutcome outcome, String payout) {
        return new BetSettledEvent(UUID.randomUUID(), bet.betId(), bet.userId(), bet.matchId(), outcome,
                new BigDecimal(payout), Instant.now());
    }

    private RecordMetadata publish(BetSettledEvent event) throws Exception {
        return kafka.send(Topics.BET_SETTLED, event.betId().toString(), EventJson.write(event)).get()
                .getRecordMetadata();
    }

    /** Waits until bet-service has consumed (and committed) the given record. */
    private void awaitConsumed(RecordMetadata record) {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafkaContainer.getBootstrapServers()))) {
            await().atMost(TIMEOUT).until(() -> {
                OffsetAndMetadata committed = admin.listConsumerGroupOffsets(GROUP)
                        .partitionsToOffsetAndMetadata().get().get(partition);
                return committed != null && committed.offset() > record.offset();
            });
        }
    }

    // --- Reading the results ---

    private String bet(UUID betId) throws Exception {
        return mvc.perform(get("/bets/{id}", betId)).andReturn().getResponse().getContentAsString();
    }

    private void awaitBetStatus(UUID betId, String expected) {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat((String) JsonPath.read(bet(betId), "$.status"))
                .isEqualTo(expected));
    }

    /** The user's score in Redis in cents, or null if not on the leaderboard. */
    private Double score(UUID user) {
        return redis.opsForZSet().score("leaderboard", user.toString());
    }

    /** A live {@code GET /bets/stream} connection that parses events as they arrive. */
    private final class StreamClient implements AutoCloseable {

        record Event(String id, JsonNode data) {
        }

        final List<Event> events = new CopyOnWriteArrayList<>();
        final List<String> comments = new CopyOnWriteArrayList<>();
        private final HttpResponse<Stream<String>> response;
        private final Thread reader;

        StreamClient(UUID user) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/bets/stream?userId=" + user))
                    .header("Accept", "text/event-stream").GET().build();
            response = HttpClient.newHttpClient().sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                    .get(10, TimeUnit.SECONDS);
            reader = Thread.ofVirtual().start(this::read);
            await().atMost(TIMEOUT).until(() -> comments.contains("connected"));
        }

        private void read() {
            String id = null;
            StringBuilder data = new StringBuilder();
            try (Stream<String> lines = response.body()) {
                for (String line : (Iterable<String>) lines::iterator) {
                    if (line.isEmpty()) {
                        if (data.length() > 0) {
                            events.add(new Event(id, JSON.readTree(data.toString())));
                        }
                        id = null;
                        data.setLength(0);
                    } else if (line.startsWith(":")) {
                        comments.add(line.substring(1));
                    } else if (line.startsWith("id:")) {
                        id = line.substring(3);
                    } else if (line.startsWith("data:")) {
                        data.append(line.substring(5));
                    }
                }
            } catch (Exception e) {
                // stream closed
            }
        }

        List<JsonNode> eventsFor(UUID betId) {
            return events.stream().filter(event -> event.id().equals(betId.toString())).map(Event::data).toList();
        }

        @Override
        public void close() {
            reader.interrupt();
            response.body().close();
        }
    }

    // --- Scenarios ---

    @Test
    void wonBetIsStoredStreamedAndCountedOnTheLeaderboard() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = acceptedBet(user);

        try (StreamClient stream = new StreamClient(user)) {
            publish(settled(bet, BetOutcome.WON, "105.00"));

            awaitBetStatus(bet.betId(), "WON");
            assertThat(bet(bet.betId())).contains("\"status\":\"WON\",\"payout\":105.00");
            await().atMost(TIMEOUT).until(() -> !stream.eventsFor(bet.betId()).isEmpty());
            JsonNode event = stream.eventsFor(bet.betId()).getFirst();
            assertThat(event.get("status").asText()).isEqualTo("WON");
            assertThat(event.get("payout").decimalValue()).isEqualByComparingTo("105.00");
        }
        await().atMost(TIMEOUT).until(() -> score(user) != null);
        assertThat(score(user)).isEqualTo(10500.0);
        String board = mvc.perform(get("/leaderboard").param("limit", "100")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> entries = JsonPath.read(board, "$[?(@.userId == '%s')]".formatted(user));
        assertThat(entries).singleElement().satisfies(entry -> {
            assertThat(((Number) entry.get("totalWinnings")).doubleValue()).isEqualTo(105.00);
            assertThat((Integer) entry.get("rank")).isPositive();
        });
    }

    @Test
    void twoWinsAddUpToTheCent() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet first = acceptedBet(user);
        PlacedBet second = acceptedBet(user);

        publish(settled(first, BetOutcome.WON, "105.00"));
        publish(settled(second, BetOutcome.WON, "0.10"));

        await().atMost(TIMEOUT).until(() -> Double.valueOf(10510.0).equals(score(user)));
    }

    @Test
    void lostBetIsStoredAndStreamedButNotCounted() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = acceptedBet(user);

        try (StreamClient stream = new StreamClient(user)) {
            awaitConsumed(publish(settled(bet, BetOutcome.LOST, "0")));

            assertThat(bet(bet.betId())).contains("\"status\":\"LOST\",\"payout\":0.00");
            await().atMost(TIMEOUT).until(() -> !stream.eventsFor(bet.betId()).isEmpty());
            assertThat(stream.eventsFor(bet.betId()).getFirst().get("status").asText()).isEqualTo("LOST");
        }
        assertThat(score(user)).isNull();
    }

    @Test
    void duplicateBetSettledSendsNoEventAndKeepsTheScore() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = acceptedBet(user);
        BetSettledEvent event = settled(bet, BetOutcome.WON, "105.00");

        try (StreamClient stream = new StreamClient(user)) {
            publish(event);
            await().atMost(TIMEOUT).until(() -> stream.eventsFor(bet.betId()).size() == 1);

            awaitConsumed(publish(event));
            // A later bet of the same user proves the stream moved past the duplicate.
            PlacedBet sentinel = pendingBet(user);
            await().atMost(TIMEOUT).until(() -> stream.eventsFor(sentinel.betId()).size() == 1);

            assertThat(stream.eventsFor(bet.betId())).hasSize(1);
        }
        assertThat(score(user)).isEqualTo(10500.0);
        assertThat(bet(bet.betId())).contains("\"status\":\"WON\",\"payout\":105.00");
    }

    @Test
    void settlementOfARejectedBetIsIgnored() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = pendingBet(user);
        kafka.send(Topics.WALLET_FUNDS_REJECTED, bet.betId().toString(), EventJson.write(new WalletFundsRejectedEvent(
                UUID.randomUUID(), bet.betId(), user, new BigDecimal("50.00"), "INSUFFICIENT_FUNDS", Instant.now())))
                .get();
        awaitBetStatus(bet.betId(), "REJECTED");

        awaitConsumed(publish(settled(bet, BetOutcome.WON, "105.00")));

        assertThat(bet(bet.betId())).contains("\"status\":\"REJECTED\"").doesNotContain("payout");
        assertThat(score(user)).isNull();
    }

    @Test
    void unknownBetAndMalformedPayloadAreDeadLetteredAndTheNextEventProcessed() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = acceptedBet(user);
        PlacedBet unknown = new PlacedBet(UUID.randomUUID(), user, bet.matchId());
        String key = bet.betId().toString();

        // Same key, so all three land on one partition in this order.
        kafka.send(Topics.BET_SETTLED, key, EventJson.write(settled(unknown, BetOutcome.WON, "500.00"))).get();
        kafka.send(Topics.BET_SETTLED, key, "not-json").get();
        publish(settled(bet, BetOutcome.WON, "105.00"));

        awaitBetStatus(bet.betId(), "WON");
        await().atMost(TIMEOUT).until(() -> Double.valueOf(10500.0).equals(score(user)));
        assertThat(DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(), "bet.settled.DLT", key, TIMEOUT))
                .isNotNull();
    }

    @Test
    void sameBetSettledEventTwiceIsAppliedOnce() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = acceptedBet(user);
        BetSettledEvent event = settled(bet, BetOutcome.WON, "105.00");

        publish(event);
        awaitBetStatus(bet.betId(), "WON");
        awaitConsumed(publish(event));

        assertThat(score(user)).isEqualTo(10500.0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class,
                event.eventId())).isEqualTo(1);
    }

    @Test
    void leaderboardOutageOnTheFirstDeliveryIsHealedByTheRetryAndCountedOnce() throws Exception {
        UUID user = UUID.randomUUID();
        PlacedBet bet = acceptedBet(user);
        // Redis refuses the first leaderboard update of this bet; the real adapter handles the rest.
        doThrow(new ServiceUnavailableException("leaderboard cannot be updated: Redis is unavailable",
                new RedisConnectionFailureException("connection refused")))
                .doCallRealMethod()
                .when(leaderboard).recordWin(eq(bet.betId()), any(), any());

        RecordMetadata record = publish(settled(bet, BetOutcome.WON, "105.00"));

        awaitConsumed(record);
        verify(leaderboard, atLeast(2)).recordWin(eq(bet.betId()), any(), any());
        assertThat(bet(bet.betId())).contains("\"status\":\"WON\",\"payout\":105.00");
        assertThat(score(user)).isEqualTo(10500.0);
        assertThat(redis.opsForSet().isMember("leaderboard:counted", bet.betId().toString())).isTrue();
    }
}
