package pl.betstream.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;
import pl.betstream.wallet.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.wallet.adapters.outbound.persistence.SpringDataOutboxRepository;

/**
 * wallet-service's half of the bet saga against Kafka, PostgreSQL and Redis (design D12). The test
 * acts as bet-service: it publishes {@code bet.placed} with the shared contract types and reads
 * {@code wallet.funds-reserved} / {@code wallet.funds-rejected} back from Kafka.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FundsReservationIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private SpringDataOutboxRepository outboxRepository;

    // --- Helpers ---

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

    /** Publishes like bet-service's relay: keyed by betId; returns the partition it landed on. */
    private int publish(BetPlacedEvent event) throws Exception {
        return kafka.send(Topics.BET_PLACED, event.betId().toString(), EventJson.write(event)).get()
                .getRecordMetadata().partition();
    }

    private void publish(int partition, String key, String payload) throws Exception {
        kafka.send(Topics.BET_PLACED, partition, key, payload).get();
    }

    private void expectWallet(UUID user, String available, String reserved) throws Exception {
        mvc.perform(get("/wallets/{userId}", user))
                .andExpect(status().isOk())
                .andExpect(content().string("""
                        {"userId":"%s","available":%s,"reserved":%s}""".formatted(user, available, reserved)));
    }

    private int reserveEntries(UUID betId) {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE type = 'RESERVE' AND bet_id = ?",
                Integer.class, betId);
    }

    /**
     * Every funds outcome message from the beginning of both topics, read until one keyed by
     * {@code untilKey} has arrived and no more messages follow. The relay publishes in creation
     * order and waits for each acknowledgement, so everything stored before that outcome is read.
     */
    private List<ConsumerRecord<String, String>> outcomesUntil(UUID untilKey) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "funds-reservation-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> all = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(Topics.WALLET_FUNDS_RESERVED, Topics.WALLET_FUNDS_REJECTED));
            await().atMost(TIMEOUT).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(all::add);
                return all.stream().anyMatch(r -> untilKey.toString().equals(r.key()));
            });
            ConsumerRecords<String, String> more;
            do {
                more = consumer.poll(Duration.ofMillis(1000));
                more.forEach(all::add);
            } while (!more.isEmpty());
        }
        return all;
    }

    private static List<ConsumerRecord<String, String>> keyed(List<ConsumerRecord<String, String>> records,
            UUID key) {
        return records.stream().filter(r -> key.toString().equals(r.key())).toList();
    }

    private void awaitOutboxSent(UUID betId) {
        await().atMost(TIMEOUT).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM outbox WHERE aggregate_id = ? AND status = 'SENT'", Integer.class, betId) > 0);
    }

    // --- Stake reserved when funds suffice ---

    @Test
    void enoughFundsAreReserved() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent bet = bet(user, "30");

        publish(bet);

        ConsumerRecord<String, String> message = keyed(outcomesUntil(bet.betId()), bet.betId()).getFirst();
        assertThat(message.topic()).isEqualTo(Topics.WALLET_FUNDS_RESERVED);
        WalletFundsReservedEvent event = EventJson.read(message.value(), WalletFundsReservedEvent.class);
        assertThat(event.betId()).isEqualTo(bet.betId());
        assertThat(event.userId()).isEqualTo(user);
        assertThat(event.amount()).isEqualTo(new BigDecimal("30.00"));
        expectWallet(user, "70.00", "30.00");
        assertThat(reserveEntries(bet.betId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT amount FROM transactions WHERE bet_id = ?", BigDecimal.class,
                bet.betId())).isEqualTo(new BigDecimal("30.00"));
        awaitOutboxSent(bet.betId());
    }

    @Test
    void exactlyEnoughFundsAreReserved() throws Exception {
        UUID user = walletWith("30");
        BetPlacedEvent bet = bet(user, "30");

        publish(bet);

        assertThat(keyed(outcomesUntil(bet.betId()), bet.betId()).getFirst().topic())
                .isEqualTo(Topics.WALLET_FUNDS_RESERVED);
        expectWallet(user, "0.00", "30.00");
    }

    // --- Rejections ---

    @Test
    void insufficientFundsAreRejected() throws Exception {
        UUID user = walletWith("20");
        BetPlacedEvent bet = bet(user, "30");

        publish(bet);

        ConsumerRecord<String, String> message = keyed(outcomesUntil(bet.betId()), bet.betId()).getFirst();
        assertThat(message.topic()).isEqualTo(Topics.WALLET_FUNDS_REJECTED);
        WalletFundsRejectedEvent event = EventJson.read(message.value(), WalletFundsRejectedEvent.class);
        assertThat(event.reason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(event.amount()).isEqualTo(new BigDecimal("30.00"));
        expectWallet(user, "20.00", "0.00");
        assertThat(reserveEntries(bet.betId())).isZero();
    }

    @Test
    void userWithoutWalletIsRejected() throws Exception {
        UUID user = UUID.randomUUID();
        BetPlacedEvent bet = bet(user, "30");

        publish(bet);

        ConsumerRecord<String, String> message = keyed(outcomesUntil(bet.betId()), bet.betId()).getFirst();
        assertThat(message.topic()).isEqualTo(Topics.WALLET_FUNDS_REJECTED);
        assertThat(EventJson.read(message.value(), WalletFundsRejectedEvent.class).reason())
                .isEqualTo("WALLET_NOT_FOUND");
        mvc.perform(get("/wallets/{userId}", user)).andExpect(status().isNotFound());
    }

    // --- Stake reserved at most once per bet ---

    @Test
    void duplicateDeliveryReservesOnceAndPublishesOneOutcome() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent bet = bet(user, "30");
        int partition = publish(bet);
        keyed(outcomesUntil(bet.betId()), bet.betId());

        publish(partition, bet.betId().toString(), EventJson.write(bet));
        // A marker on the same partition: once its outcome exists, the duplicate was processed.
        BetPlacedEvent marker = bet(UUID.randomUUID(), "1");
        publish(partition, marker.betId().toString(), EventJson.write(marker));

        List<ConsumerRecord<String, String>> outcomes = outcomesUntil(marker.betId());
        assertThat(keyed(outcomes, bet.betId())).hasSize(1);
        assertThat(reserveEntries(bet.betId())).isEqualTo(1);
        expectWallet(user, "70.00", "30.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ?", Integer.class,
                bet.betId())).isEqualTo(1);
    }

    // --- No overdraft under concurrent bets ---

    @Test
    void twoBetsCompetingForTheSameFunds() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent first = bet(user, "60");
        BetPlacedEvent second = bet(user, "60");

        publish(first);
        publish(second);

        outcomesUntil(first.betId());
        List<ConsumerRecord<String, String>> outcomes = outcomesUntil(second.betId());
        List<String> topics = new ArrayList<>();
        topics.addAll(keyed(outcomes, first.betId()).stream().map(ConsumerRecord::topic).toList());
        topics.addAll(keyed(outcomes, second.betId()).stream().map(ConsumerRecord::topic).toList());
        assertThat(topics).containsExactlyInAnyOrder(Topics.WALLET_FUNDS_RESERVED, Topics.WALLET_FUNDS_REJECTED);
        expectWallet(user, "40.00", "60.00");
        assertThat(reserveEntries(first.betId()) + reserveEntries(second.betId())).isEqualTo(1);
    }

    // --- Outcome and balance change are atomic ---

    @Test
    void failingOutboxRollsBackAndTheEventIsProcessedAgain() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent bet = bet(user, "30");
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(invocation -> {
            OutboxEntity record = invocation.getArgument(0);
            if (record.aggregateId().equals(bet.betId()) && attempts.getAndIncrement() == 0) {
                throw new IllegalStateException("outbox unavailable");
            }
            // The spy of a Spring Data interface forwards to the real repository through its default answer.
            return mockingDetails(outboxRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).when(outboxRepository).save(any(OutboxEntity.class));

        publish(bet);

        assertThat(keyed(outcomesUntil(bet.betId()), bet.betId())).singleElement()
                .satisfies(m -> assertThat(m.topic()).isEqualTo(Topics.WALLET_FUNDS_RESERVED));
        assertThat(attempts.get()).as("the failed attempt was retried").isEqualTo(2);
        verify(outboxRepository, atLeast(2)).save(any(OutboxEntity.class));
        expectWallet(user, "70.00", "30.00");
        assertThat(reserveEntries(bet.betId())).as("the failed attempt left no ledger entry").isEqualTo(1);
    }

    // --- Unprocessable events do not block the partition ---

    @Test
    void malformedPayloadIsDeadLetteredAndTheNextEventProcessed() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent bet = bet(user, "30");
        int partition = 0;
        String key = "garbage-" + UUID.randomUUID();

        publish(partition, key, "not-json");
        publish(partition, bet.betId().toString(), EventJson.write(bet));

        assertThat(keyed(outcomesUntil(bet.betId()), bet.betId()).getFirst().topic())
                .isEqualTo(Topics.WALLET_FUNDS_RESERVED);
        expectWallet(user, "70.00", "30.00");
        ConsumerRecord<String, String> dead = DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(),
                "bet.placed.DLT", key, TIMEOUT);
        assertThat(dead.value()).isEqualTo("not-json");
        assertThat(DeadLetters.header(dead, "kafka_dlt-original-topic")).isEqualTo(Topics.BET_PLACED);
        assertThat(DeadLetters.header(dead, "kafka_dlt-original-consumer-group")).isEqualTo("wallet-service");
    }
}
