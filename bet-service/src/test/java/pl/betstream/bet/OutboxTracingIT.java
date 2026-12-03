package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;
import pl.betstream.events.WalletFundsReservedEvent;

/**
 * The trace context crosses HTTP → outbox → Kafka and Kafka → outbox → Kafka (specs distributed-tracing
 * and outbox-relay, Stage 7). Tracing is on as in production, without span export. The test's own messages
 * go through a plain producer, so the only {@code traceparent} on them is the one the test sets.
 */
@SpringBootTest(properties = "management.otlp.tracing.export.enabled=false")
@AutoConfigureMockMvc
@AutoConfigureObservability
@Import(TestcontainersConfiguration.class)
class OutboxTracingIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaContainer kafkaContainer;

    private KafkaProducer<String, String> producer;

    @AfterEach
    void closeProducer() {
        if (producer != null) {
            producer.close();
        }
    }

    @Test
    void betPlacedContinuesTheTraceOfThePostRequest() throws Exception {
        UUID matchId = openMatch();
        String traceId = randomTraceId();

        UUID betId = placeBet(UUID.randomUUID(), matchId, traceparent(traceId));

        String stored = jdbc.queryForObject("SELECT trace_context FROM outbox WHERE aggregate_id = ? AND topic = ?",
                String.class, betId, Topics.BET_PLACED);
        assertThat(stored).contains("\"traceparent\":\"00-" + traceId + "-");
        ConsumerRecord<String, String> message = awaitMessage(Topics.BET_PLACED, betId);
        assertThat(traceIdOf(message)).isEqualTo(traceId);
    }

    @Test
    void betAcceptedContinuesTheTraceOfTheFundsReservedMessage() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, matchId, traceparent(randomTraceId()));
        String walletTraceId = randomTraceId();

        send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), EventJson.write(new WalletFundsReservedEvent(
                UUID.randomUUID(), betId, user, new BigDecimal("50.00"), Instant.now())), traceparent(walletTraceId));

        ConsumerRecord<String, String> message = awaitMessage(Topics.BET_ACCEPTED, betId);
        assertThat(traceIdOf(message)).isEqualTo(walletTraceId);
    }

    // --- fixtures ---

    private UUID openMatch() throws Exception {
        UUID matchId = UUID.randomUUID();
        send(Topics.MATCH_EVENTS, matchId.toString(), EventJson.write(new MatchEvent(UUID.randomUUID(), matchId,
                MatchEventType.STARTED, "Lions", "Tigers", Instant.parse("2026-12-03T15:00:00Z"), null,
                Instant.now())), null);
        send(Topics.ODDS_UPDATED, matchId.toString(), EventJson.write(new OddsUpdatedEvent(UUID.randomUUID(), matchId,
                "1X2", Map.of("1", new BigDecimal("2.10"), "X", new BigDecimal("3.40"), "2", new BigDecimal("3.00")),
                1, Instant.now())), null);
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(status().isOk()));
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("STARTED")));
        return matchId;
    }

    private UUID placeBet(UUID user, UUID matchId, String traceparent) throws Exception {
        String body = mvc.perform(post("/bets")
                        .header("traceparent", traceparent)
                        .header("X-User-Id", user.toString())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}""".formatted(matchId)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.betId"));
    }

    private void send(String topic, String key, String payload, String traceparent) throws Exception {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of(
                    ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                    ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                    ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        }
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
        if (traceparent != null) {
            record.headers().add("traceparent", traceparent.getBytes(StandardCharsets.UTF_8));
        }
        producer.send(record).get();
    }

    /** Reads {@code topic} from the beginning until a message about {@code betId} arrives. */
    private ConsumerRecord<String, String> awaitMessage(String topic, UUID betId) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "outbox-tracing-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            consumer.subscribe(List.of(topic));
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

    /** The trace id of the message's {@code traceparent} header ({@code 00-<trace>-<span>-<flags>}). */
    private static String traceIdOf(ConsumerRecord<String, String> message) {
        Header header = message.headers().lastHeader("traceparent");
        assertThat(header).as("traceparent header").isNotNull();
        return new String(header.value(), StandardCharsets.UTF_8).split("-")[1];
    }

    private static String randomTraceId() {
        byte[] bytes = new byte[16];
        ThreadLocalRandom.current().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String traceparent(String traceId) {
        return "00-" + traceId + "-b7ad6b7169203331-01";
    }
}
