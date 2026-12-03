package pl.betstream.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.Topics;

/**
 * settlement-service against Kafka and PostgreSQL (design D12). The test acts as bet-service and
 * odds-feed: it publishes {@code bet.accepted} and {@code match.events} with the shared contract
 * types and reads {@code bet.settled} back from Kafka.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class SettlementFlowIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String GROUP = "settlement-service";

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private JdbcTemplate jdbc;

    // --- Helpers ---

    private static BetAcceptedEvent bet(UUID matchId, String selection, String stake, String odds) {
        return new BetAcceptedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), matchId, selection,
                new BigDecimal(stake), new BigDecimal(odds), Instant.now());
    }

    private static MatchEvent matchEvent(UUID matchId, MatchEventType type, String result) {
        return new MatchEvent(UUID.randomUUID(), matchId, type, "Lions", "Tigers",
                Instant.parse("2026-12-03T15:00:00Z"), result, Instant.now());
    }

    /** Publishes like bet-service's relay: keyed by matchId. */
    private RecordMetadata publish(BetAcceptedEvent event) throws Exception {
        return kafka.send(Topics.BET_ACCEPTED, event.matchId().toString(), EventJson.write(event)).get()
                .getRecordMetadata();
    }

    /** Publishes like odds-feed: keyed by matchId. */
    private RecordMetadata publish(MatchEvent event) throws Exception {
        return kafka.send(Topics.MATCH_EVENTS, event.matchId().toString(), EventJson.write(event)).get()
                .getRecordMetadata();
    }

    /** Waits until settlement-service has consumed (and committed) the given record. */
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

    /**
     * Every {@code bet.settled} message from the beginning of the topic, read until all of
     * {@code keys} have arrived and no more messages follow.
     */
    private List<ConsumerRecord<String, String>> settledUntil(UUID... keys) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "settlement-flow-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> all = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(Topics.BET_SETTLED));
            await().atMost(TIMEOUT).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(all::add);
                return List.of(keys).stream()
                        .allMatch(key -> all.stream().anyMatch(r -> key.toString().equals(r.key())));
            });
            ConsumerRecords<String, String> more;
            do {
                more = consumer.poll(Duration.ofMillis(1000));
                more.forEach(all::add);
            } while (!more.isEmpty());
        }
        return all;
    }

    private static List<BetSettledEvent> keyed(List<ConsumerRecord<String, String>> records, UUID key) {
        return records.stream().filter(r -> key.toString().equals(r.key()))
                .map(r -> EventJson.read(r.value(), BetSettledEvent.class)).toList();
    }

    private int settlementsOf(UUID matchId) {
        return jdbc.queryForObject("SELECT count(*) FROM settlements WHERE match_id = ?", Integer.class, matchId);
    }

    private void awaitAccepted(UUID betId) {
        await().atMost(TIMEOUT).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM accepted_bets WHERE bet_id = ?", Integer.class, betId) == 1);
    }

    // --- Scenarios of specs/bet-settlement ---

    @Test
    void winnersAndLosersArePublishedOnBetSettledKeyedByBetId() throws Exception {
        UUID match = UUID.randomUUID();
        BetAcceptedEvent a = bet(match, "1", "50.00", "2.10");
        BetAcceptedEvent b = bet(match, "2", "20.00", "3.00");
        publish(a);
        publish(b);
        awaitAccepted(a.betId());
        awaitAccepted(b.betId());

        publish(matchEvent(match, MatchEventType.FINISHED, "1"));

        List<ConsumerRecord<String, String>> settled = settledUntil(a.betId(), b.betId());
        assertThat(keyed(settled, a.betId())).singleElement().satisfies(event -> {
            assertThat(event.outcome()).isEqualTo(BetOutcome.WON);
            assertThat(event.payout()).isEqualTo(new BigDecimal("105.00"));
            assertThat(event.userId()).isEqualTo(a.userId());
            assertThat(event.matchId()).isEqualTo(match);
        });
        assertThat(keyed(settled, b.betId())).singleElement().satisfies(event -> {
            assertThat(event.outcome()).isEqualTo(BetOutcome.LOST);
            assertThat(event.payout()).isEqualTo(new BigDecimal("0.00"));
            assertThat(event.userId()).isEqualTo(b.userId());
        });
        await().atMost(TIMEOUT).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE aggregate_id IN (?, ?) AND status = 'SENT'", Integer.class,
                a.betId(), b.betId()) == 2);
    }

    @Test
    void truncatedPayoutIsPublished() throws Exception {
        UUID match = UUID.randomUUID();
        BetAcceptedEvent bet = bet(match, "X", "33.33", "1.55");
        publish(bet);
        awaitAccepted(bet.betId());

        publish(matchEvent(match, MatchEventType.FINISHED, "X"));

        assertThat(keyed(settledUntil(bet.betId()), bet.betId())).singleElement()
                .satisfies(event -> assertThat(event.payout()).isEqualTo(new BigDecimal("51.66")));
    }

    @Test
    void matchWithoutBetsSettlesNothing() throws Exception {
        UUID match = UUID.randomUUID();

        awaitConsumed(publish(matchEvent(match, MatchEventType.FINISHED, "2")));

        assertThat(jdbc.queryForObject("SELECT result FROM matches WHERE match_id = ?", String.class, match))
                .isEqualTo("2");
        assertThat(settlementsOf(match)).isZero();
    }

    @Test
    void createdAndStartedEventsSettleNothing() throws Exception {
        UUID match = UUID.randomUUID();
        BetAcceptedEvent bet = bet(match, "1", "10", "2.00");
        publish(bet);
        awaitAccepted(bet.betId());

        publish(matchEvent(match, MatchEventType.CREATED, null));
        awaitConsumed(publish(matchEvent(match, MatchEventType.STARTED, null)));

        assertThat(settlementsOf(match)).isZero();
        assertThat(jdbc.queryForList("SELECT result FROM matches WHERE match_id = ?", String.class, match))
                .allSatisfy(result -> assertThat(result).isNull());
    }

    @Test
    void duplicateEventsSettleAndPublishOnce() throws Exception {
        UUID match = UUID.randomUUID();
        BetAcceptedEvent bet = bet(match, "1", "50", "2.10");
        publish(bet);
        publish(bet);
        awaitAccepted(bet.betId());
        MatchEvent finished = matchEvent(match, MatchEventType.FINISHED, "1");
        publish(finished);
        settledUntil(bet.betId());

        publish(finished);
        awaitConsumed(publish(matchEvent(match, MatchEventType.FINISHED, "1")));
        awaitConsumed(publish(bet));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM accepted_bets WHERE bet_id = ?", Integer.class,
                bet.betId())).isEqualTo(1);
        assertThat(settlementsOf(match)).isEqualTo(1);
        assertThat(keyed(settledUntil(bet.betId()), bet.betId())).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id IN (?, ?)",
                Integer.class, bet.eventId(), finished.eventId())).isEqualTo(2);
    }

    @Test
    void betAcceptedAfterFinishedIsSettledAtOnce() throws Exception {
        UUID match = UUID.randomUUID();
        awaitConsumed(publish(matchEvent(match, MatchEventType.FINISHED, "X")));

        BetAcceptedEvent bet = bet(match, "X", "10.00", "3.40");
        publish(bet);

        assertThat(keyed(settledUntil(bet.betId()), bet.betId())).singleElement().satisfies(event -> {
            assertThat(event.outcome()).isEqualTo(BetOutcome.WON);
            assertThat(event.payout()).isEqualTo(new BigDecimal("34.00"));
        });
    }

    @Test
    void unreadablePayloadIsDeadLetteredAndLaterEventsAreProcessed() throws Exception {
        UUID match = UUID.randomUUID();
        BetAcceptedEvent bet = bet(match, "2", "10", "2.00");
        kafka.send(Topics.BET_ACCEPTED, match.toString(), "not-json").get();
        publish(bet);
        awaitAccepted(bet.betId());
        kafka.send(Topics.MATCH_EVENTS, match.toString(), "not-json").get();

        publish(matchEvent(match, MatchEventType.FINISHED, "2"));

        assertThat(keyed(settledUntil(bet.betId()), bet.betId())).singleElement()
                .satisfies(event -> assertThat(event.outcome()).isEqualTo(BetOutcome.WON));
        for (String topic : new String[] {"bet.accepted.DLT", "match.events.DLT"}) {
            assertThat(DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(), topic, match.toString(), TIMEOUT)
                    .value()).isEqualTo("not-json");
        }
    }
}
