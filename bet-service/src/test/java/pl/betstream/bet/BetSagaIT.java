package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeast;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.bet.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;

/**
 * The bet saga end to end against Kafka, PostgreSQL and Redis (design D12). The test plays
 * wallet-service: it reads {@code bet.placed} and answers on {@code wallet.funds-*} with the real
 * contract types. Covers specs bet-acceptance and bet-status-stream; the stream is read over real
 * HTTP with {@code java.net.http}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class BetSagaIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Instant KICKOFF = Instant.parse("2026-12-03T15:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    private int port;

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

    // --- Catalog and odds ---

    /** A STARTED match with odds 1: 2.10. */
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

    // --- Bets ---

    /** Places a 50.00 bet at 2.10 and returns its id; the bet is PENDING. */
    private UUID placeBet(UUID user, UUID matchId) throws Exception {
        MockHttpServletResponse response = mvc.perform(post("/bets")
                        .header("X-User-Id", user.toString())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}""".formatted(matchId)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse();
        return UUID.fromString(JsonPath.read(response.getContentAsString(), "$.betId"));
    }

    private String betStatus(UUID betId) throws Exception {
        return JsonPath.read(mvc.perform(get("/bets/{id}", betId)).andReturn().getResponse().getContentAsString(),
                "$.status");
    }

    private void awaitBetStatus(UUID betId, String expected) {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(betStatus(betId)).isEqualTo(expected));
    }

    private int acceptedRecords(UUID betId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ? AND topic = ?",
                Integer.class, betId, Topics.BET_ACCEPTED);
    }

    // --- Playing wallet-service ---

    private void fundsReserved(UUID betId, UUID user) throws Exception {
        kafka.send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), EventJson.write(new WalletFundsReservedEvent(
                UUID.randomUUID(), betId, user, new BigDecimal("50.00"), Instant.now()))).get();
    }

    private void fundsRejected(UUID betId, UUID user, String reason) throws Exception {
        kafka.send(Topics.WALLET_FUNDS_REJECTED, betId.toString(), EventJson.write(new WalletFundsRejectedEvent(
                UUID.randomUUID(), betId, user, new BigDecimal("50.00"), reason, Instant.now()))).get();
    }

    private KafkaConsumer<String, String> consumer(String topic) {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "bet-saga-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    /** Reads {@code topic} from the beginning until a message about {@code betId} arrives. */
    private ConsumerRecord<String, String> awaitMessage(String topic, UUID betId) {
        try (KafkaConsumer<String, String> consumer = consumer(topic)) {
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            await().atMost(TIMEOUT).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (record.value().contains(betId.toString())) {
                        found.add(record);
                    }
                });
                return !found.isEmpty();
            });
            return found.get(0);
        }
    }

    /** All messages about {@code betId} on {@code topic}, read for {@code window}. */
    private List<ConsumerRecord<String, String>> messagesAbout(String topic, UUID betId, Duration window) {
        try (KafkaConsumer<String, String> consumer = consumer(topic)) {
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            long end = System.nanoTime() + window.toNanos();
            while (System.nanoTime() < end) {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (record.value().contains(betId.toString())) {
                        found.add(record);
                    }
                });
            }
            return found;
        }
    }

    // --- bet-acceptance ---

    @Test
    void fundsReservedAcceptsTheBetAndPublishesBetAccepted() throws Exception {
        UUID user = UUID.randomUUID();
        UUID matchId = openMatch();
        UUID betId = placeBet(user, matchId);

        BetPlacedEvent placed = EventJson.read(awaitMessage(Topics.BET_PLACED, betId).value(), BetPlacedEvent.class);
        fundsReserved(placed.betId(), placed.userId());

        awaitBetStatus(betId, "ACCEPTED");
        mvc.perform(get("/bets/{id}", betId)).andExpect(jsonPath("$.rejectionReason").doesNotExist());
        ConsumerRecord<String, String> record = awaitMessage(Topics.BET_ACCEPTED, betId);
        assertThat(record.key()).isEqualTo(matchId.toString());
        BetAcceptedEvent accepted = EventJson.read(record.value(), BetAcceptedEvent.class);
        assertThat(accepted.betId()).isEqualTo(betId);
        assertThat(accepted.userId()).isEqualTo(user);
        assertThat(accepted.matchId()).isEqualTo(matchId);
        assertThat(accepted.selection()).isEqualTo("1");
        assertThat(accepted.stake()).isEqualByComparingTo("50.00");
        assertThat(accepted.odds()).isEqualByComparingTo("2.10");
        await().atMost(TIMEOUT).until(() -> jdbc.queryForObject(
                "SELECT status FROM outbox WHERE aggregate_id = ? AND topic = ?", String.class, betId,
                Topics.BET_ACCEPTED).equals("SENT"));
    }

    @Test
    void insufficientFundsRejectsTheBetWithoutBetAccepted() throws Exception {
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());

        fundsRejected(betId, user, "INSUFFICIENT_FUNDS");

        awaitBetStatus(betId, "REJECTED");
        mvc.perform(get("/bets/{id}", betId)).andExpect(jsonPath("$.rejectionReason").value("INSUFFICIENT_FUNDS"));
        assertThat(acceptedRecords(betId)).isZero();
        assertThat(messagesAbout(Topics.BET_ACCEPTED, betId, Duration.ofSeconds(2))).isEmpty();
    }

    @Test
    void failingBetAcceptedLeavesTheBetPendingAndTheEventIsRetried() throws Exception {
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());
        doThrow(new DataAccessResourceFailureException("outbox unavailable")).when(outboxRepository)
                .save(argThat(entity -> entity != null && Topics.BET_ACCEPTED.equals(entity.topic())
                        && entity.aggregateId().equals(betId)));

        fundsReserved(betId, user);

        // First attempt plus retries: the event is processed again.
        await().atMost(TIMEOUT).untilAsserted(() -> verify(outboxRepository, atLeast(2))
                .save(argThat(entity -> entity != null && Topics.BET_ACCEPTED.equals(entity.topic())
                        && entity.aggregateId().equals(betId))));
        assertThat(betStatus(betId)).isEqualTo("PENDING");
        assertThat(acceptedRecords(betId)).isZero();
    }

    @Test
    void duplicateFundsReservedKeepsOneBetAccepted(CapturedOutput output) throws Exception {
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());
        fundsReserved(betId, user);
        awaitBetStatus(betId, "ACCEPTED");

        fundsReserved(betId, user);

        await().atMost(TIMEOUT).until(() -> output.getOut().contains("Ignoring repeated wallet outcome for bet " + betId));
        assertThat(betStatus(betId)).isEqualTo("ACCEPTED");
        assertThat(acceptedRecords(betId)).isEqualTo(1);
    }

    @Test
    void sameFundsReservedEventTwiceIsRecognisedByItsEventId(CapturedOutput output) throws Exception {
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());
        String event = EventJson.write(new WalletFundsReservedEvent(UUID.randomUUID(), betId, user,
                new BigDecimal("50.00"), Instant.now()));
        kafka.send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), event).get();
        awaitBetStatus(betId, "ACCEPTED");

        kafka.send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), event).get();

        await().atMost(TIMEOUT).until(() -> output.getOut().contains("for bet " + betId + ": already processed"));
        assertThat(acceptedRecords(betId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class,
                EventJson.read(event, WalletFundsReservedEvent.class).eventId())).isEqualTo(1);
    }

    @Test
    void contradictingOutcomeIsLoggedAndIgnored(CapturedOutput output) throws Exception {
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());
        fundsRejected(betId, user, "INSUFFICIENT_FUNDS");
        awaitBetStatus(betId, "REJECTED");

        fundsReserved(betId, user);

        await().atMost(TIMEOUT).until(() -> output.getOut().contains(
                "Ignoring contradicting wallet outcome for bet " + betId));
        assertThat(output.getOut()).containsPattern("WARN .*Ignoring contradicting wallet outcome for bet " + betId);
        assertThat(betStatus(betId)).isEqualTo("REJECTED");
        assertThat(acceptedRecords(betId)).isZero();
    }

    @Test
    void unknownBetIsDeadLetteredAndTheNextMessageProcessed(CapturedOutput output) throws Exception {
        UUID unknown = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());

        // Same key, so both land on one partition in this order.
        kafka.send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), EventJson.write(new WalletFundsReservedEvent(
                UUID.randomUUID(), unknown, user, new BigDecimal("50.00"), Instant.now()))).get();
        fundsReserved(betId, user);

        awaitBetStatus(betId, "ACCEPTED");
        assertThat(output.getOut()).contains(unknown.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bets WHERE id = ?", Integer.class, unknown)).isZero();
        assertThat(DeadLetters.header(DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(),
                "wallet.funds-reserved.DLT", betId.toString(), TIMEOUT), "kafka_dlt-exception-cause-fqcn"))
                .isEqualTo("pl.betstream.bet.application.UnknownBetException");
    }

    @Test
    void malformedPayloadIsDeadLetteredAndTheNextMessageProcessed() throws Exception {
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, openMatch());

        kafka.send(Topics.WALLET_FUNDS_REJECTED, betId.toString(), "not-json").get();
        fundsRejected(betId, user, "WALLET_NOT_FOUND");

        awaitBetStatus(betId, "REJECTED");
        mvc.perform(get("/bets/{id}", betId)).andExpect(jsonPath("$.rejectionReason").value("WALLET_NOT_FOUND"));
        assertThat(DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(), "wallet.funds-rejected.DLT",
                betId.toString(), TIMEOUT).value()).isEqualTo("not-json");
    }

    // --- bet-status-stream ---

    /** A live {@code GET /bets/stream} connection that parses events as they arrive. */
    private final class StreamClient implements AutoCloseable {

        record Event(String name, String id, JsonNode data) {
        }

        final HttpResponse<Stream<String>> response;
        final List<Event> events = new CopyOnWriteArrayList<>();
        final List<String> comments = new CopyOnWriteArrayList<>();
        private final Thread reader;

        StreamClient(String query) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/bets/stream" + query))
                    .header("Accept", "text/event-stream").GET().build();
            response = HttpClient.newHttpClient().sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                    .get(10, TimeUnit.SECONDS);
            reader = Thread.ofVirtual().start(this::read);
        }

        private void read() {
            String name = null;
            String id = null;
            StringBuilder data = new StringBuilder();
            try (Stream<String> lines = response.body()) {
                for (String line : (Iterable<String>) lines::iterator) {
                    if (line.isEmpty()) {
                        if (data.length() > 0) {
                            events.add(new Event(name, id, JSON.readTree(data.toString())));
                        }
                        name = null;
                        id = null;
                        data.setLength(0);
                    } else if (line.startsWith(":")) {
                        comments.add(line.substring(1));
                    } else if (line.startsWith("event:")) {
                        name = line.substring(6);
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

        List<Event> eventsFor(UUID betId) {
            return events.stream().filter(event -> event.id().equals(betId.toString())).toList();
        }

        List<String> statusesOf(UUID betId) {
            return eventsFor(betId).stream().map(event -> event.data().get("status").asText()).toList();
        }

        @Override
        public void close() {
            reader.interrupt();
            response.body().close();
        }
    }

    @Test
    void userStreamSeesPendingThenAcceptedOnlyForItsUserAndNothingForADuplicate(CapturedOutput output)
            throws Exception {
        UUID user = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID matchId = openMatch();

        try (StreamClient stream = new StreamClient("?userId=" + user)) {
            assertThat(stream.response.statusCode()).isEqualTo(200);
            assertThat(stream.response.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("text/event-stream"));
            await().atMost(TIMEOUT).until(() -> stream.comments.contains("connected"));

            UUID betId = placeBet(user, matchId);
            UUID othersBet = placeBet(other, matchId);
            fundsReserved(othersBet, other);
            fundsReserved(betId, user);

            await().atMost(TIMEOUT).until(() -> stream.statusesOf(betId).size() == 2);
            assertThat(stream.statusesOf(betId)).containsExactly("PENDING", "ACCEPTED");
            StreamClient.Event acceptedEvent = stream.eventsFor(betId).get(1);
            assertThat(acceptedEvent.name()).isEqualTo("bet-status");
            assertThat(acceptedEvent.data().get("userId").asText()).isEqualTo(user.toString());
            assertThat(acceptedEvent.data().get("stake").decimalValue()).isEqualByComparingTo("50.00");
            awaitBetStatus(othersBet, "ACCEPTED");

            // Duplicate outcome: no event. A later bet of the same user proves the stream moved on.
            fundsReserved(betId, user);
            await().atMost(TIMEOUT).until(() -> output.getOut().contains(
                    "Ignoring repeated wallet outcome for bet " + betId));
            UUID sentinel = placeBet(user, matchId);
            await().atMost(TIMEOUT).until(() -> stream.statusesOf(sentinel).size() == 1);

            assertThat(stream.statusesOf(betId)).containsExactly("PENDING", "ACCEPTED");
            assertThat(stream.eventsFor(othersBet)).isEmpty();
            assertThat(stream.events).allSatisfy(event ->
                    assertThat(event.data().get("userId").asText()).isEqualTo(user.toString()));
        }
    }

    @Test
    void unfilteredStreamSeesRejectionWithReason() throws Exception {
        UUID user = UUID.randomUUID();
        UUID matchId = openMatch();

        try (StreamClient stream = new StreamClient("")) {
            UUID betId = placeBet(user, matchId);
            fundsRejected(betId, user, "INSUFFICIENT_FUNDS");

            await().atMost(TIMEOUT).until(() -> stream.statusesOf(betId).size() == 2);
            assertThat(stream.statusesOf(betId)).containsExactly("PENDING", "REJECTED");
            assertThat(stream.eventsFor(betId).get(1).data().get("rejectionReason").asText())
                    .isEqualTo("INSUFFICIENT_FUNDS");
        }
    }

    @Test
    void disconnectedClientDoesNotAffectBets() throws Exception {
        UUID user = UUID.randomUUID();
        UUID matchId = openMatch();
        StreamClient stream = new StreamClient("?userId=" + user);
        stream.close();

        UUID betId = placeBet(user, matchId);
        fundsReserved(betId, user);

        awaitBetStatus(betId, "ACCEPTED");
        assertThat(acceptedRecords(betId)).isEqualTo(1);
    }

    @Test
    void malformedUserIdIs400() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/bets/stream?userId=alice"))
                .header("Accept", "text/event-stream").GET().build(), HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    }
}
