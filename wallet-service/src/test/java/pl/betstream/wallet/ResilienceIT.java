package pl.betstream.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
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
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;
import pl.betstream.wallet.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.wallet.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.wallet.application.port.in.ReserveFunds;

/**
 * Stage 6 resilience suite for wallet-service against Kafka, PostgreSQL and Redis (design D8): duplicate
 * deliveries never move money twice, concurrent bets on one wallet never overdraw it, and a poison pill
 * ends up on the dead-letter topic after the configured retries. The test plays bet-service and
 * settlement-service by publishing their events.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ResilienceIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String GROUP = "wallet-service";
    /** {@code betstream.kafka.consumer.retry.max-retries} in src/test/resources/config/application.yml. */
    private static final int MAX_RETRIES = 2;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReserveFunds reserveFunds;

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

    private static BetPlacedEvent placed(UUID user, String stake) {
        return new BetPlacedEvent(UUID.randomUUID(), UUID.randomUUID(), user, UUID.randomUUID(), "1",
                new BigDecimal(stake), new BigDecimal("2.00"), Instant.now());
    }

    private static BetSettledEvent won(BetPlacedEvent bet, String payout) {
        return new BetSettledEvent(UUID.randomUUID(), bet.betId(), bet.userId(), bet.matchId(), BetOutcome.WON,
                new BigDecimal(payout), Instant.now());
    }

    private RecordMetadata publish(String topic, String key, Object event) throws Exception {
        return kafka.send(topic, key, EventJson.write(event)).get().getRecordMetadata();
    }

    /** Waits until wallet-service has consumed (and committed) the given record. */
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

    private Map<String, Object> wallet(UUID user) {
        return jdbc.queryForMap("SELECT available, reserved FROM wallets WHERE user_id = ?", user);
    }

    private int ledgerEntries(UUID betId, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE bet_id = ? AND type = ?",
                Integer.class, betId, type);
    }

    private int processed(UUID eventId) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class,
                eventId);
    }

    private int outcomes(UUID betId) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ?", Integer.class, betId);
    }

    // --- Duplicate BetPlacedEvent delivered twice does not reserve funds twice ---

    @Test
    void duplicateBetPlacedEventDoesNotReserveFundsTwice() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent bet = placed(user, "40");

        publish(Topics.BET_PLACED, bet.betId().toString(), bet);
        awaitConsumed(publish(Topics.BET_PLACED, bet.betId().toString(), bet));

        assertThat(wallet(user)).containsEntry("available", new BigDecimal("60.00"))
                .containsEntry("reserved", new BigDecimal("40.00"));
        assertThat(ledgerEntries(bet.betId(), "RESERVE")).isEqualTo(1);
        assertThat(outcomes(bet.betId())).as("one funds outcome for bet-service").isEqualTo(1);
        assertThat(processed(bet.eventId())).isEqualTo(1);
    }

    // --- Duplicate BetSettledEvent delivered twice does not double the wallet payout ---

    @Test
    void duplicateBetSettledEventDoesNotDoubleThePayout() throws Exception {
        UUID user = walletWith("30");
        BetPlacedEvent bet = placed(user, "30");
        awaitConsumed(publish(Topics.BET_PLACED, bet.betId().toString(), bet));
        assertThat(wallet(user)).containsEntry("reserved", new BigDecimal("30.00"));
        BetSettledEvent settled = won(bet, "60");

        publish(Topics.BET_SETTLED, bet.betId().toString(), settled);
        awaitConsumed(publish(Topics.BET_SETTLED, bet.betId().toString(), settled));

        assertThat(wallet(user)).containsEntry("available", new BigDecimal("60.00"))
                .containsEntry("reserved", new BigDecimal("0.00"));
        assertThat(ledgerEntries(bet.betId(), "PAYOUT")).isEqualTo(1);
        assertThat(processed(settled.eventId())).isEqualTo(1);
    }

    // --- Parallel bets on the same wallet never let available go below 0 ---

    /** Records the lowest {@code available} of a wallet seen while it runs. */
    private final class BalanceSampler implements AutoCloseable {

        private final AtomicBoolean running = new AtomicBoolean(true);
        private final AtomicReference<BigDecimal> lowest = new AtomicReference<>();
        private final Thread thread;

        BalanceSampler(UUID user) {
            thread = new Thread(() -> {
                while (running.get()) {
                    BigDecimal available = jdbc.queryForObject("SELECT available FROM wallets WHERE user_id = ?",
                            BigDecimal.class, user);
                    lowest.accumulateAndGet(available, (a, b) -> a == null || b.compareTo(a) < 0 ? b : a);
                }
            }, "balance-sampler");
            thread.start();
        }

        BigDecimal lowest() {
            return lowest.get();
        }

        @Override
        public void close() throws InterruptedException {
            running.set(false);
            thread.join();
        }
    }

    /**
     * The wallet half of parallel {@code POST /bets}: every accepted POST becomes one {@code bet.placed}.
     * Published from 10 threads at once with different keys, so they spread over all partitions and are
     * reserved by 3 consumer threads in parallel, competing for the same wallet row.
     */
    @Test
    void parallelBetsOnOneWalletNeverOverdrawIt() throws Exception {
        UUID user = walletWith("100");
        List<BetPlacedEvent> bets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            bets.add(placed(user, "30"));
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(bets.size());
        try (BalanceSampler sampler = new BalanceSampler(user)) {
            List<Future<RecordMetadata>> sent = new ArrayList<>();
            for (BetPlacedEvent bet : bets) {
                sent.add(pool.submit(() -> {
                    start.await();
                    return publish(Topics.BET_PLACED, bet.betId().toString(), bet);
                }));
            }
            start.countDown();
            for (Future<RecordMetadata> future : sent) {
                future.get();
            }
            await().atMost(TIMEOUT).until(() -> bets.stream().allMatch(bet -> outcomes(bet.betId()) == 1));
            sampler.close();
            assertThat(sampler.lowest()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        } finally {
            pool.shutdownNow();
        }

        long reserved = bets.stream().filter(bet -> ledgerEntries(bet.betId(), "RESERVE") == 1).count();
        assertThat(reserved).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox WHERE topic = ? AND aggregate_id IN ("
                + String.join(",", bets.stream().map(bet -> "'" + bet.betId() + "'").toList()) + ")",
                Integer.class, Topics.WALLET_FUNDS_REJECTED)).isEqualTo(7);
        assertThat(wallet(user)).containsEntry("available", new BigDecimal("10.00"))
                .containsEntry("reserved", new BigDecimal("90.00"));
    }

    /**
     * The same race without Kafka in between: 5 reservations of one wallet at the same instant. Conflicts
     * are retried by wallet-service itself, so every call ends in a decision, none in an error.
     */
    @Test
    void concurrentReservationsAreRetriedAndNeverOverdraw() throws Exception {
        UUID user = walletWith("100");
        int calls = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(calls);
        List<Future<ReserveFunds.Outcome>> results = new ArrayList<>();
        try (BalanceSampler sampler = new BalanceSampler(user)) {
            for (int i = 0; i < calls; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return reserveFunds.reserve(UUID.randomUUID(), UUID.randomUUID(), user, new BigDecimal("30"));
                }));
            }
            start.countDown();
            List<ReserveFunds.Outcome> outcomes = new ArrayList<>();
            for (Future<ReserveFunds.Outcome> result : results) {
                outcomes.add(result.get());
            }
            sampler.close();

            assertThat(outcomes).filteredOn(o -> o == ReserveFunds.Outcome.RESERVED).hasSize(3);
            assertThat(outcomes).filteredOn(o -> o == ReserveFunds.Outcome.REJECTED_INSUFFICIENT_FUNDS).hasSize(2);
            assertThat(sampler.lowest()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        } finally {
            pool.shutdownNow();
        }
        assertThat(wallet(user)).containsEntry("available", new BigDecimal("10.00"))
                .containsEntry("reserved", new BigDecimal("90.00"));
    }

    // --- Poison-pill message moves to bet.placed.DLT after the configured retries ---

    @Test
    void poisonPillMovesToTheDeadLetterTopicAfterTheConfiguredRetries() throws Exception {
        UUID user = walletWith("100");
        BetPlacedEvent poison = placed(user, "30");
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(invocation -> {
            OutboxEntity record = invocation.getArgument(0);
            if (record.aggregateId().equals(poison.betId())) {
                attempts.incrementAndGet();
                throw new IllegalStateException("outbox unavailable");
            }
            return mockingDetails(outboxRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).when(outboxRepository).save(any(OutboxEntity.class));
        BetPlacedEvent next = placed(user, "20");
        int partition = 1;

        kafka.send(Topics.BET_PLACED, partition, poison.betId().toString(), EventJson.write(poison)).get();
        kafka.send(Topics.BET_PLACED, partition, next.betId().toString(), EventJson.write(next)).get();

        ConsumerRecord<String, String> dead = DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(),
                "bet.placed.DLT", poison.betId().toString(), TIMEOUT);
        assertThat(attempts).as("first attempt plus retries").hasValue(1 + MAX_RETRIES);
        assertThat(dead.value()).isEqualTo(EventJson.write(poison));
        assertThat(DeadLetters.header(dead, "kafka_dlt-original-topic")).isEqualTo(Topics.BET_PLACED);
        assertThat(DeadLetters.header(dead, "kafka_dlt-original-consumer-group")).isEqualTo(GROUP);
        assertThat(DeadLetters.header(dead, "kafka_dlt-exception-cause-fqcn"))
                .isEqualTo(IllegalStateException.class.getName());

        await().atMost(TIMEOUT).until(() -> ledgerEntries(next.betId(), "RESERVE") == 1);
        assertThat(ledgerEntries(poison.betId(), "RESERVE")).as("the poison pill changed nothing").isZero();
        assertThat(processed(poison.eventId())).isZero();
        assertThat(outcomes(poison.betId())).isZero();
        assertThat(wallet(user)).containsEntry("available", new BigDecimal("80.00"));
    }
}
