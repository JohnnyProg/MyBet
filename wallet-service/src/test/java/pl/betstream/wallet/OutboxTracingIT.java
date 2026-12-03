package pl.betstream.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;

/**
 * wallet-service continues the bet's trace: {@code bet.placed} → outbox → {@code wallet.funds-*}, and a
 * dead-lettered {@code bet.placed} keeps its trace (specs distributed-tracing and outbox-relay, Stage 7).
 * Tracing is on as in production, without span export. The test's own messages go through a plain
 * producer, so the only {@code traceparent} on them is the one the test sets.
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
    private KafkaContainer kafkaContainer;

    private KafkaProducer<String, String> producer;

    @AfterEach
    void closeProducer() {
        if (producer != null) {
            producer.close();
        }
    }

    @Test
    void fundsReservedContinuesTheTraceOfBetPlaced() throws Exception {
        BetPlacedEvent bet = bet(walletWith("100"), "30");
        String traceId = randomTraceId();

        send(bet.betId().toString(), EventJson.write(bet), traceId);

        assertThat(traceIdOf(awaitKeyed(Topics.WALLET_FUNDS_RESERVED, bet.betId().toString()))).isEqualTo(traceId);
    }

    @Test
    void fundsRejectedContinuesTheTraceOfBetPlaced() throws Exception {
        BetPlacedEvent bet = bet(walletWith("10"), "30");
        String traceId = randomTraceId();

        send(bet.betId().toString(), EventJson.write(bet), traceId);

        assertThat(traceIdOf(awaitKeyed(Topics.WALLET_FUNDS_REJECTED, bet.betId().toString()))).isEqualTo(traceId);
    }

    @Test
    void deadLetteredMessageKeepsItsTrace() throws Exception {
        String key = "garbage-" + UUID.randomUUID();
        String traceId = randomTraceId();

        send(key, "not-json", traceId);

        assertThat(traceIdOf(awaitKeyed(Topics.BET_PLACED + ".DLT", key))).isEqualTo(traceId);
    }

    // --- fixtures ---

    private UUID walletWith(String amount) throws Exception {
        UUID user = UUID.randomUUID();
        mvc.perform(post("/wallets/{userId}/deposits", user)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + "}"))
                .andExpect(status().isCreated());
        return user;
    }

    private static BetPlacedEvent bet(UUID user, String stake) {
        return new BetPlacedEvent(UUID.randomUUID(), UUID.randomUUID(), user, UUID.randomUUID(), "1",
                new BigDecimal(stake), new BigDecimal("2.10"), Instant.now());
    }

    /** Publishes to {@code bet.placed} like bet-service's relay, with a {@code traceparent} of {@code traceId}. */
    private void send(String key, String payload, String traceId) throws Exception {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of(
                    ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                    ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                    ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        }
        ProducerRecord<String, String> record = new ProducerRecord<>(Topics.BET_PLACED, key, payload);
        record.headers().add("traceparent",
                ("00-" + traceId + "-b7ad6b7169203331-01").getBytes(StandardCharsets.UTF_8));
        producer.send(record).get();
    }

    private ConsumerRecord<String, String> awaitKeyed(String topic, String key) {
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
                    if (key.equals(record.key())) {
                        found.add(record);
                    }
                });
                return !found.isEmpty();
            });
            return found.getFirst();
        }
    }

    /** The trace id of the message's (last) {@code traceparent} header, the one consumers read. */
    private static String traceIdOf(ConsumerRecord<String, String> message) {
        String traceparent = DeadLetters.header(message, "traceparent");
        assertThat(traceparent).as("traceparent header").isNotNull();
        return traceparent.split("-")[1];
    }

    private static String randomTraceId() {
        byte[] bytes = new byte[16];
        ThreadLocalRandom.current().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
