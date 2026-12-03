package pl.betstream.wallet.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.events.EventJson;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;
import pl.betstream.wallet.TestcontainersConfiguration;
import pl.betstream.wallet.adapters.outbound.outbox.OutboxFundsOutcomes;
import pl.betstream.wallet.adapters.outbound.outbox.OutboxTraceContext;
import pl.betstream.wallet.application.ReserveFundsService;
import pl.betstream.wallet.application.port.in.ReserveFunds;
import pl.betstream.wallet.application.ConcurrentWalletUpdateException;
import pl.betstream.wallet.application.port.out.LedgerEntryAlreadyExistsException;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.Wallet;

/**
 * Flyway V1 and the wallet adapters against PostgreSQL. Not wrapped in a test transaction: every
 * call commits (or rolls back) on its own, like in production; tables are emptied before each test.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TestcontainersConfiguration.Postgres.class, JpaWallets.class, JpaLedger.class, SpringTransactions.class,
        OutboxFundsOutcomes.class, OutboxTraceContext.class, JdbcProcessedEvents.class,
        WalletPersistenceIT.FixedClock.class})
class WalletPersistenceIT {

    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @MockitoSpyBean
    private SpringDataOutboxRepository outbox;

    @Autowired
    private OutboxFundsOutcomes outcomes;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JpaWallets wallets;

    @Autowired
    private JpaLedger ledger;

    @Autowired
    private SpringTransactions transactions;

    @Autowired
    private JdbcProcessedEvents processedEvents;

    @BeforeEach
    void emptyTables() {
        jdbc.update("TRUNCATE wallets, transactions, outbox, processed_events");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private UUID insertWallet(String available, String reserved) {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO wallets (user_id, available, reserved, created_at) VALUES (?, ?::numeric, ?::numeric, now())",
                userId, available, reserved);
        return userId;
    }

    private UUID insertLedgerRow(UUID walletId, String type, UUID betId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO transactions (id, wallet_id, type, amount, bet_id, created_at) VALUES (?, ?, ?, 10, ?, now())",
                id, walletId, type, betId);
        return id;
    }

    // --- Migration and constraints ---

    @Test
    void flywayAppliedV1() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class);

        assertThat(applied).isEqualTo(1);
        for (String table : new String[] {"wallets", "transactions", "outbox"}) {
            assertThat(jdbc.queryForObject("SELECT to_regclass('public." + table + "')::text", String.class))
                    .isEqualTo(table);
        }
    }

    @Test
    void flywayAppliedV2() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '2' AND success", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.transactions_one_settlement_per_bet')::text",
                String.class)).isEqualTo("transactions_one_settlement_per_bet");
    }

    @Test
    void settlementRowsAreAccepted() {
        UUID wallet = insertWallet("0", "0");
        insertLedgerRow(wallet, "PAYOUT", UUID.randomUUID());
        insertLedgerRow(wallet, "SETTLEMENT_LOSS", UUID.randomUUID());

        assertThat(count("transactions")).isEqualTo(2);
    }

    @Test
    void settlementRowsWithoutBetIdAreRejected() {
        UUID wallet = insertWallet("0", "0");

        assertThatThrownBy(() -> insertLedgerRow(wallet, "PAYOUT", null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bet_id_iff_bet_type");
        assertThatThrownBy(() -> insertLedgerRow(wallet, "SETTLEMENT_LOSS", null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bet_id_iff_bet_type");
    }

    @Test
    void secondSettlementForOneBetIsRejected() {
        UUID wallet = insertWallet("0", "0");
        UUID bet = UUID.randomUUID();
        insertLedgerRow(wallet, "RESERVE", bet);
        insertLedgerRow(wallet, "PAYOUT", bet);

        for (String type : new String[] {"PAYOUT", "SETTLEMENT_LOSS"}) {
            assertThatThrownBy(() -> insertLedgerRow(wallet, type, bet))
                    .as(type)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("transactions_one_settlement_per_bet");
        }
        assertThat(count("transactions")).isEqualTo(2);
    }

    @Test
    void validRowsAreAccepted() {
        UUID wallet = insertWallet("0", "0");
        insertLedgerRow(wallet, "DEPOSIT", null);
        insertLedgerRow(wallet, "RESERVE", UUID.randomUUID());

        assertThat(count("transactions")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT version FROM wallets", Long.class)).isZero();
    }

    @Test
    void negativeAvailableIsRejected() {
        UUID wallet = insertWallet("10", "0");

        assertThatThrownBy(() -> jdbc.update("UPDATE wallets SET available = -0.01 WHERE user_id = ?", wallet))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("wallets_available_non_negative");
    }

    @Test
    void negativeReservedIsRejected() {
        assertThatThrownBy(() -> insertWallet("0", "-0.01"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("wallets_reserved_non_negative");
    }

    @Test
    void depositWithBetIdIsRejected() {
        UUID wallet = insertWallet("0", "0");

        assertThatThrownBy(() -> insertLedgerRow(wallet, "DEPOSIT", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bet_id_iff_bet_type");
    }

    @Test
    void reserveWithoutBetIdIsRejected() {
        UUID wallet = insertWallet("0", "0");

        assertThatThrownBy(() -> insertLedgerRow(wallet, "RESERVE", null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bet_id_iff_bet_type");
    }

    @Test
    void secondReserveForOneBetIsRejected() {
        UUID wallet = insertWallet("0", "0");
        UUID bet = UUID.randomUUID();
        insertLedgerRow(wallet, "RESERVE", bet);

        assertThatThrownBy(() -> insertLedgerRow(wallet, "RESERVE", bet))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("transactions_one_reserve_per_bet");
        assertThat(count("transactions")).isEqualTo(1);
    }

    @Test
    void unknownLedgerTypeIsRejected() {
        UUID wallet = insertWallet("0", "0");

        assertThatThrownBy(() -> insertLedgerRow(wallet, "REFUND", UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("transactions_type_check");
    }

    @Test
    void ledgerRowsCannotBeUpdated() {
        UUID wallet = insertWallet("0", "0");
        UUID id = insertLedgerRow(wallet, "DEPOSIT", null);

        assertThatThrownBy(() -> jdbc.update("UPDATE transactions SET amount = 999 WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only: UPDATE");
        assertThat(jdbc.queryForObject("SELECT amount FROM transactions", java.math.BigDecimal.class))
                .isEqualByComparingTo("10");
    }

    @Test
    void ledgerRowsCannotBeDeleted() {
        UUID wallet = insertWallet("0", "0");
        UUID id = insertLedgerRow(wallet, "DEPOSIT", null);

        assertThatThrownBy(() -> jdbc.update("DELETE FROM transactions WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only: DELETE");
        assertThat(count("transactions")).isEqualTo(1);
    }

    @Test
    void ledgerRowNeedsAnExistingWallet() {
        assertThatThrownBy(() -> insertLedgerRow(UUID.randomUUID(), "DEPOSIT", null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void sentOutboxRowNeedsSentAt() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO outbox (id, aggregate_id, topic, message_key, payload, status, created_at, sent_at)
                VALUES (?, ?, 'wallet.funds-reserved', 'k', '{}', 'SENT', now(), NULL)""",
                UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("sent_at_when_sent");
    }

    // --- Adapters ---

    @Test
    void openIfMissingTwiceCreatesOneEmptyWallet() {
        UUID user = UUID.randomUUID();

        wallets.openIfMissing(user, NOW);
        wallets.openIfMissing(user, NOW.plusSeconds(60));

        assertThat(count("wallets")).isEqualTo(1);
        Wallet wallet = wallets.find(user).orElseThrow();
        assertThat(wallet.available()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(wallet.version()).isZero();
        assertThat(wallets.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void saveAndAppendInOneTransactionAreStoredTogether() {
        UUID user = UUID.randomUUID();
        UUID depositId = UUID.randomUUID();

        transactions.inTransaction(() -> {
            wallets.openIfMissing(user, NOW);
            wallets.save(wallets.find(user).orElseThrow().deposit(new BigDecimal("100")));
            ledger.append(LedgerEntry.deposit(depositId, user, new BigDecimal("100"), NOW));
            return null;
        });

        Wallet wallet = wallets.find(user).orElseThrow();
        assertThat(wallet.available()).isEqualTo(new BigDecimal("100.00"));
        assertThat(wallet.version()).isEqualTo(1);
        LedgerEntry entry = ledger.findById(depositId).orElseThrow();
        assertThat(entry).isEqualTo(LedgerEntry.deposit(depositId, user, new BigDecimal("100"), NOW));
    }

    @Test
    void failureInsideTheTransactionRollsBackBoth() {
        UUID user = UUID.randomUUID();
        wallets.openIfMissing(user, NOW);

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            wallets.save(wallets.find(user).orElseThrow().deposit(new BigDecimal("100")));
            ledger.append(LedgerEntry.deposit(UUID.randomUUID(), user, new BigDecimal("100"), NOW));
            throw new IllegalStateException("boom");
        })).hasMessage("boom");

        assertThat(wallets.find(user).orElseThrow().available()).isEqualTo(new BigDecimal("0.00"));
        assertThat(count("transactions")).isZero();
    }

    @Test
    void reservationIsFoundByBet() {
        UUID user = UUID.randomUUID();
        UUID bet = UUID.randomUUID();
        wallets.openIfMissing(user, NOW);

        ledger.append(LedgerEntry.reservation(UUID.randomUUID(), user, bet, BigDecimal.TEN, NOW));

        assertThat(ledger.hasReservation(bet)).isTrue();
        assertThat(ledger.hasReservation(UUID.randomUUID())).isFalse();
    }

    @Test
    void reservationAndSettlementAreFoundByBet() {
        UUID user = UUID.randomUUID();
        UUID bet = UUID.randomUUID();
        UUID otherBet = UUID.randomUUID();
        wallets.openIfMissing(user, NOW);
        LedgerEntry reservation = LedgerEntry.reservation(UUID.randomUUID(), user, bet, new BigDecimal("30"), NOW);
        ledger.append(reservation);
        ledger.append(LedgerEntry.reservation(UUID.randomUUID(), user, otherBet, BigDecimal.TEN, NOW));

        assertThat(ledger.findReservation(bet)).contains(reservation);
        assertThat(ledger.findReservation(UUID.randomUUID())).isEmpty();
        assertThat(ledger.hasSettlement(bet)).isFalse();

        ledger.append(LedgerEntry.payout(UUID.randomUUID(), user, bet, new BigDecimal("63"), NOW));
        ledger.append(LedgerEntry.settlementLoss(UUID.randomUUID(), user, otherBet, BigDecimal.TEN, NOW));

        assertThat(ledger.hasSettlement(bet)).isTrue();
        assertThat(ledger.hasSettlement(otherBet)).isTrue();
        assertThat(ledger.hasSettlement(UUID.randomUUID())).isFalse();
        assertThat(ledger.findReservation(bet)).contains(reservation);
    }

    @Test
    void staleVersionIsAnOptimisticLockFailure() {
        UUID user = UUID.randomUUID();
        wallets.openIfMissing(user, NOW);
        Wallet stale = wallets.find(user).orElseThrow();
        wallets.save(stale.deposit(BigDecimal.TEN));

        assertThatThrownBy(() -> wallets.save(stale.deposit(new BigDecimal("20"))))
                .isInstanceOfSatisfying(ConcurrentWalletUpdateException.class,
                        e -> assertThat(e.userId()).isEqualTo(user));

        Wallet stored = wallets.find(user).orElseThrow();
        assertThat(stored.available()).isEqualTo(new BigDecimal("10.00"));
        assertThat(stored.version()).isEqualTo(1);
    }

    @Test
    void concurrentCommitBetweenReadAndSaveIsAnOptimisticLockFailure() {
        UUID user = UUID.randomUUID();
        wallets.openIfMissing(user, NOW);

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            Wallet read = wallets.find(user).orElseThrow();
            // another writer commits on its own thread (own connection) after our read
            Thread writer = new Thread(() -> jdbc.update(
                    "UPDATE wallets SET available = 5, version = version + 1 WHERE user_id = ?", user));
            writer.start();
            join(writer);
            wallets.save(read.deposit(BigDecimal.TEN));
            return null;
        })).isInstanceOf(ConcurrentWalletUpdateException.class);

        assertThat(wallets.find(user).orElseThrow().available()).isEqualTo(new BigDecimal("5.00"));
    }

    @Test
    void duplicateLedgerIdIsReportedDistinctly() {
        UUID user = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        wallets.openIfMissing(user, NOW);
        ledger.append(LedgerEntry.deposit(id, user, BigDecimal.TEN, NOW));

        assertThatThrownBy(() -> ledger.append(LedgerEntry.deposit(id, user, BigDecimal.ONE, NOW)))
                .isInstanceOfSatisfying(LedgerEntryAlreadyExistsException.class,
                        e -> assertThat(e.entryId()).isEqualTo(id));
        assertThat(count("transactions")).isEqualTo(1);
    }

    // --- Reservation: wallet, ledger and outbox in one transaction ---

    private ReserveFundsService reserveFunds() {
        return new ReserveFundsService(wallets, ledger, outcomes, processedEvents, transactions,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private UUID walletWith(String available) {
        UUID user = UUID.randomUUID();
        transactions.inTransaction(() -> {
            wallets.openIfMissing(user, NOW);
            wallets.save(wallets.find(user).orElseThrow().deposit(new BigDecimal(available)));
            ledger.append(LedgerEntry.deposit(UUID.randomUUID(), user, new BigDecimal(available), NOW));
            return null;
        });
        return user;
    }

    @Test
    void reservationWritesWalletLedgerAndOnePendingOutboxRow() {
        UUID user = walletWith("100");
        UUID bet = UUID.randomUUID();

        assertThat(reserveFunds().reserve(UUID.randomUUID(), bet, user, new BigDecimal("30"))).isEqualTo(ReserveFunds.Outcome.RESERVED);

        Wallet wallet = wallets.find(user).orElseThrow();
        assertThat(wallet.available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("30.00"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE type = 'RESERVE' AND bet_id = ?",
                Integer.class, bet)).isEqualTo(1);
        assertThat(count("outbox")).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox");
        assertThat(row.get("aggregate_id")).isEqualTo(bet);
        assertThat(row.get("topic")).isEqualTo("wallet.funds-reserved");
        assertThat(row.get("message_key")).isEqualTo(bet.toString());
        assertThat(row.get("status")).isEqualTo("PENDING");
        WalletFundsReservedEvent event = EventJson.read((String) row.get("payload"), WalletFundsReservedEvent.class);
        assertThat(event.eventId()).isEqualTo(row.get("id"));
        assertThat(event.betId()).isEqualTo(bet);
        assertThat(event.userId()).isEqualTo(user);
        assertThat(event.amount()).isEqualTo(new BigDecimal("30.00"));
        assertThat(event.occurredAt()).isEqualTo(NOW);
    }

    @Test
    void rejectionWritesOnlyAPendingOutboxRow() {
        UUID user = walletWith("20");
        UUID bet = UUID.randomUUID();

        assertThat(reserveFunds().reserve(UUID.randomUUID(), bet, user, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.REJECTED_INSUFFICIENT_FUNDS);

        assertThat(wallets.find(user).orElseThrow().available()).isEqualTo(new BigDecimal("20.00"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM transactions WHERE type = 'RESERVE'", Integer.class))
                .isZero();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox");
        assertThat(row.get("topic")).isEqualTo("wallet.funds-rejected");
        assertThat(row.get("message_key")).isEqualTo(bet.toString());
        WalletFundsRejectedEvent event = EventJson.read((String) row.get("payload"), WalletFundsRejectedEvent.class);
        assertThat(event.reason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(event.amount()).isEqualTo(new BigDecimal("30.00"));
    }

    @Test
    void outboxFailureRollsBackWalletAndLedger() {
        UUID user = walletWith("100");
        UUID bet = UUID.randomUUID();
        doThrow(new IllegalStateException("outbox down")).when(outbox).save(any(OutboxEntity.class));

        assertThatThrownBy(() -> reserveFunds().reserve(UUID.randomUUID(), bet, user, new BigDecimal("30"))).hasMessage("outbox down");

        Wallet wallet = wallets.find(user).orElseThrow();
        assertThat(wallet.available()).isEqualTo(new BigDecimal("100.00"));
        assertThat(wallet.reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(ledger.hasReservation(bet)).isFalse();
        assertThat(count("outbox")).isZero();
    }

    @Test
    void outboxFailureDoesNotRecordTheEvent() {
        UUID user = walletWith("100");
        UUID event = UUID.randomUUID();
        doThrow(new IllegalStateException("outbox down")).when(outbox).save(any(OutboxEntity.class));

        assertThatThrownBy(() -> reserveFunds().reserve(event, UUID.randomUUID(), user, new BigDecimal("30")));

        assertThat(count("processed_events")).isZero();
    }

    // --- processed_events (Stage 6) ---

    @Test
    void processedEventIsRecordedOnceAndARepeatReportsFalse() {
        UUID event = UUID.randomUUID();

        assertThat(transactions.inTransaction(() -> processedEvents.markProcessed(event))).isTrue();
        assertThat(transactions.inTransaction(() -> processedEvents.markProcessed(event))).isFalse();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM processed_events");
        assertThat(row.get("event_id")).isEqualTo(event);
        assertThat(((java.sql.Timestamp) row.get("processed_at")).toInstant()).isEqualTo(NOW);
    }

    @Test
    void sameEventReservesOnceAndIsRecordedOnce() {
        UUID user = walletWith("100");
        UUID bet = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        reserveFunds().reserve(event, bet, user, new BigDecimal("30"));
        assertThat(reserveFunds().reserve(event, bet, user, new BigDecimal("30")))
                .isEqualTo(ReserveFunds.Outcome.DUPLICATE_EVENT);

        assertThat(wallets.find(user).orElseThrow().available()).isEqualTo(new BigDecimal("70.00"));
        assertThat(count("outbox")).isEqualTo(1);
        assertThat(count("processed_events")).isEqualTo(1);
    }

    @Test
    void processedEventsOutsideATransactionAreRefused() {
        assertThatThrownBy(() -> processedEvents.markProcessed(UUID.randomUUID()))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test
    void outcomesOutsideATransactionAreRefused() {
        assertThatThrownBy(() -> outcomes.reserved(UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    private static void join(Thread thread) {
        try {
            thread.join(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
