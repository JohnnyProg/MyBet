package pl.betstream.wallet.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.wallet.TestcontainersConfiguration;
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
@Import({TestcontainersConfiguration.Postgres.class, JpaWallets.class, JpaLedger.class, SpringTransactions.class})
class WalletPersistenceIT {

    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JpaWallets wallets;

    @Autowired
    private JpaLedger ledger;

    @Autowired
    private SpringTransactions transactions;

    @BeforeEach
    void emptyTables() {
        jdbc.update("TRUNCATE wallets, transactions, outbox");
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

        assertThatThrownBy(() -> insertLedgerRow(wallet, "PAYOUT", UUID.randomUUID()))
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

    private static void join(Thread thread) {
        try {
            thread.join(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
