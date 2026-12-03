package pl.betstream.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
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
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;

/**
 * wallet-service's side of settlement against Kafka, PostgreSQL and Redis (Stage 5 design D12).
 * The test acts as bet-service and settlement-service: it publishes {@code bet.placed} to get a
 * stake reserved, then {@code bet.settled}, and checks balances and ledger through REST and SQL.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FundsSettlementIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String GROUP = "wallet-service";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private JdbcTemplate jdbc;

    // --- Helpers ---

    private int deposit(UUID user, String amount) throws Exception {
        return mvc.perform(post("/wallets/{userId}/deposits", user)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + "}"))
                .andReturn().getResponse().getStatus();
    }

    private UUID walletWith(String amount) throws Exception {
        UUID user = UUID.randomUUID();
        assertThat(deposit(user, amount)).isEqualTo(201);
        return user;
    }

    /** Publishes {@code bet.placed} like bet-service and waits until the stake is reserved. */
    private UUID reserved(UUID user, String stake) throws Exception {
        BetPlacedEvent bet = new BetPlacedEvent(UUID.randomUUID(), UUID.randomUUID(), user, UUID.randomUUID(), "1",
                new BigDecimal(stake), new BigDecimal("2.10"), Instant.now());
        kafka.send(Topics.BET_PLACED, bet.betId().toString(), EventJson.write(bet)).get();
        await().atMost(TIMEOUT).until(() -> entries(bet.betId(), "RESERVE") == 1);
        return bet.betId();
    }

    private static BetSettledEvent settled(UUID betId, UUID user, BetOutcome outcome, String payout) {
        return new BetSettledEvent(UUID.randomUUID(), betId, user, UUID.randomUUID(), outcome,
                new BigDecimal(payout), Instant.now());
    }

    /** Publishes like settlement-service's relay: keyed by betId. */
    private RecordMetadata publish(BetSettledEvent event) throws Exception {
        return kafka.send(Topics.BET_SETTLED, event.betId().toString(), EventJson.write(event)).get()
                .getRecordMetadata();
    }

    private RecordMetadata publish(int partition, String key, String payload) throws Exception {
        return kafka.send(Topics.BET_SETTLED, partition, key, payload).get().getRecordMetadata();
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

    private int entries(UUID betId, String type) {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE bet_id = ? AND type = ?",
                Integer.class, betId, type);
    }

    private BigDecimal amount(UUID betId, String type) {
        return jdbc.queryForObject("SELECT amount FROM transactions WHERE bet_id = ? AND type = ?",
                BigDecimal.class, betId, type);
    }

    private String wallet(UUID user) throws Exception {
        return mvc.perform(get("/wallets/{userId}", user)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static String balances(UUID user, String available, String reserved) {
        return """
                {"userId":"%s","available":%s,"reserved":%s}""".formatted(user, available, reserved);
    }

    private void awaitWallet(UUID user, String available, String reserved) {
        await().atMost(TIMEOUT).until(() -> wallet(user).equals(balances(user, available, reserved)));
    }

    // --- Scenarios of specs/funds-settlement ---

    @Test
    void wonBetIsPaidOut() throws Exception {
        UUID user = walletWith("100");
        UUID bet = reserved(user, "30");
        awaitWallet(user, "70.00", "30.00");

        publish(settled(bet, user, BetOutcome.WON, "63.00"));

        awaitWallet(user, "133.00", "0.00");
        assertThat(entries(bet, "PAYOUT")).isEqualTo(1);
        assertThat(amount(bet, "PAYOUT")).isEqualTo(new BigDecimal("63.00"));
    }

    @Test
    void lostBetConsumesTheStake() throws Exception {
        UUID user = walletWith("100");
        UUID bet = reserved(user, "30");

        publish(settled(bet, user, BetOutcome.LOST, "0"));

        awaitWallet(user, "70.00", "0.00");
        assertThat(entries(bet, "SETTLEMENT_LOSS")).isEqualTo(1);
        assertThat(amount(bet, "SETTLEMENT_LOSS")).isEqualTo(new BigDecimal("30.00"));
    }

    @Test
    void settlingOneBetKeepsTheOtherReserved() throws Exception {
        UUID user = walletWith("50");
        UUID a = reserved(user, "30");
        reserved(user, "20");
        awaitWallet(user, "0.00", "50.00");

        publish(settled(a, user, BetOutcome.LOST, "0"));

        awaitWallet(user, "0.00", "20.00");
    }

    @Test
    void duplicateBetSettledChangesNothing() throws Exception {
        UUID user = walletWith("100");
        UUID bet = reserved(user, "30");
        BetSettledEvent event = settled(bet, user, BetOutcome.WON, "63.00");
        publish(event);
        awaitWallet(user, "133.00", "0.00");

        awaitConsumed(publish(event));

        assertThat(wallet(user)).isEqualTo(balances(user, "133.00", "0.00"));
        assertThat(entries(bet, "PAYOUT")).isEqualTo(1);
    }

    @Test
    void unknownBetIsDeadLetteredAndLaterEventsAreProcessed() throws Exception {
        UUID user = walletWith("100");
        UUID bet = reserved(user, "30");
        UUID unknown = UUID.randomUUID();
        int partition = 2;

        publish(partition, unknown.toString(), EventJson.write(settled(unknown, user, BetOutcome.WON, "500")));
        publish(partition, "garbage", "not-json");
        publish(partition, bet.toString(), EventJson.write(settled(bet, user, BetOutcome.WON, "63")));

        awaitWallet(user, "133.00", "0.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE bet_id = ?", Integer.class, unknown))
                .isZero();
        assertThat(DeadLetters.header(DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(),
                "bet.settled.DLT", unknown.toString(), TIMEOUT), "kafka_dlt-exception-cause-fqcn"))
                .isEqualTo("pl.betstream.wallet.application.NoReservationException");
    }

    @Test
    void settlementRacingADepositLosesNeitherChange() throws Exception {
        UUID user = walletWith("30");
        UUID bet = reserved(user, "30");
        awaitWallet(user, "0.00", "30.00");

        CompletableFuture<RecordMetadata> settlement =
                CompletableFuture.supplyAsync(() -> {
                    try {
                        return publish(settled(bet, user, BetOutcome.WON, "60.00"));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
        // A deposit that loses an optimistic-lock conflict is answered 409 and retried by the client.
        await().atMost(TIMEOUT).until(() -> deposit(user, "10") == 201);
        settlement.get();

        awaitWallet(user, "70.00", "0.00");
        assertThat(jdbc.queryForList("SELECT type FROM transactions WHERE wallet_id = ? ORDER BY type",
                String.class, user)).isEqualTo(List.of("DEPOSIT", "DEPOSIT", "PAYOUT", "RESERVE"));
    }
}
