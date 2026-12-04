package pl.betstream.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SpanProcessor;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.Topics;

/**
 * settlement-service continues the traces of the messages it consumes, and {@code bet.settled} continues
 * the trace of the {@code match.events} message that settled the bet (specs distributed-tracing and
 * outbox-relay, Stage 7). Tracing is on as in production, without span export; finished spans are
 * collected in memory. The test's own messages go through a plain producer, so the only
 * {@code traceparent} on them is the one the test sets.
 */
@SpringBootTest(properties = "management.otlp.tracing.export.enabled=false")
@AutoConfigureObservability
@Import({TestcontainersConfiguration.class, OutboxTracingIT.CollectedSpans.class})
class OutboxTracingIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Queue<ReadableSpan> finishedSpans;

    private KafkaProducer<String, String> producer;

    @AfterEach
    void closeProducer() {
        if (producer != null) {
            producer.close();
        }
    }

    @Test
    void betAcceptedIsProcessedInTheSendersTrace() throws Exception {
        BetAcceptedEvent bet = bet(UUID.randomUUID());
        String traceId = randomTraceId();

        send(Topics.BET_ACCEPTED, bet.matchId().toString(), EventJson.write(bet), traceId);

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(finishedSpans).anySatisfy(span -> {
            assertThat(span.getSpanContext().getTraceId()).isEqualTo(traceId);
            assertThat(span.getKind()).isEqualTo(SpanKind.CONSUMER);
            assertThat(span.getName()).contains(Topics.BET_ACCEPTED);
        }));
    }

    @Test
    void betSettledContinuesTheTraceOfMatchFinished() throws Exception {
        UUID matchId = UUID.randomUUID();
        BetAcceptedEvent first = bet(matchId);
        BetAcceptedEvent second = bet(matchId);
        send(Topics.BET_ACCEPTED, matchId.toString(), EventJson.write(first), randomTraceId());
        send(Topics.BET_ACCEPTED, matchId.toString(), EventJson.write(second), randomTraceId());
        await().atMost(TIMEOUT).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM accepted_bets WHERE match_id = ?", Integer.class, matchId) == 2);
        String traceId = randomTraceId();

        send(Topics.MATCH_EVENTS, matchId.toString(), EventJson.write(new MatchEvent(UUID.randomUUID(), matchId,
                MatchEventType.FINISHED, "Lions", "Tigers", Instant.parse("2026-12-03T15:00:00Z"), "1",
                Instant.now())), traceId);

        assertThat(traceIdOf(awaitKeyed(Topics.BET_SETTLED, first.betId().toString()))).isEqualTo(traceId);
        assertThat(traceIdOf(awaitKeyed(Topics.BET_SETTLED, second.betId().toString()))).isEqualTo(traceId);
    }

    // --- fixtures ---

    /** Collects every finished span of the application in memory. */
    @TestConfiguration(proxyBeanMethods = false)
    static class CollectedSpans {

        @Bean
        Queue<ReadableSpan> finishedSpans() {
            return new ConcurrentLinkedQueue<>();
        }

        @Bean
        SpanProcessor collectingSpanProcessor(Queue<ReadableSpan> finishedSpans) {
            return new SpanProcessor() {
                @Override
                public void onStart(Context parentContext, ReadWriteSpan span) {
                }

                @Override
                public boolean isStartRequired() {
                    return false;
                }

                @Override
                public void onEnd(ReadableSpan span) {
                    finishedSpans.add(span);
                }

                @Override
                public boolean isEndRequired() {
                    return true;
                }
            };
        }
    }

    private static BetAcceptedEvent bet(UUID matchId) {
        return new BetAcceptedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), matchId, "1",
                new BigDecimal("50.00"), new BigDecimal("2.10"), Instant.now());
    }

    private void send(String topic, String key, String payload, String traceId) throws Exception {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of(
                    ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                    ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                    ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class));
        }
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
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
}
