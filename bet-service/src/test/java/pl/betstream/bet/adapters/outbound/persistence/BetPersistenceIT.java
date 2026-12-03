package pl.betstream.bet.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.bet.TestcontainersConfiguration;
import pl.betstream.bet.adapters.outbound.outbox.OutboxAcceptedBets;
import pl.betstream.bet.adapters.outbound.outbox.OutboxTraceContext;
import pl.betstream.bet.application.port.out.BetAlreadyExistsException;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetOutcome;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.RejectionReason;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;

/**
 * Flyway V2 and the bets/outbox adapter against PostgreSQL. Not wrapped in a test transaction: every
 * adapter call commits (or rolls back) on its own, like in production; tables are emptied before
 * each test.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TestcontainersConfiguration.Postgres.class, JpaPlacedBets.class, SpringTransactions.class,
        OutboxAcceptedBets.class, OutboxTraceContext.class, BetPersistenceIT.FixedClock.class})
class BetPersistenceIT {

    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private SpringTransactions transactions;

    @Autowired
    private OutboxAcceptedBets acceptedBets;

    @Autowired
    private JpaPlacedBets placedBets;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SpringDataOutboxRepository outbox;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void emptyTables() {
        jdbc.update("TRUNCATE bets, outbox");
    }

    private static Bet bet(UUID id, UUID user, String createdAt) {
        return Bet.restore(id, user, UUID.randomUUID(), MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), BetStatus.PENDING, Optional.empty(), Instant.parse(createdAt));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    // --- Migration and constraints ---

    @Test
    void flywayAppliedV2() {
        Integer applied = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '2' AND success", Integer.class);

        assertThat(applied).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.bets')::text", String.class)).isEqualTo("bets");
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.outbox')::text", String.class))
                .isEqualTo("outbox");
    }

    private void insertBetRow(String selection, String stake, String odds, String status) {
        jdbc.update("""
                INSERT INTO bets (id, user_id, match_id, selection, stake, odds, status, created_at)
                VALUES (?, ?, ?, ?, ?::numeric, ?::numeric, ?, now())""",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), selection, stake, odds, status);
    }

    @Test
    void validBetRowIsAccepted() {
        insertBetRow("X", "0.01", "1.01", "PENDING");

        assertThat(count("bets")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT version FROM bets", Long.class)).isZero();
    }

    @Test
    void checkRejectsZeroStake() {
        assertThatThrownBy(() -> insertBetRow("1", "0", "2.10", "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_stake_check");
    }

    @Test
    void checkRejectsOddsBelowMinimum() {
        assertThatThrownBy(() -> insertBetRow("1", "50", "1.00", "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_odds_check");
    }

    @Test
    void checkRejectsUnknownSelection() {
        assertThatThrownBy(() -> insertBetRow("3", "50", "2.10", "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_selection_check");
    }

    @Test
    void checkRejectsUnknownStatus() {
        assertThatThrownBy(() -> insertBetRow("1", "50", "2.10", "SETTLED"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_status_check");
    }

    // --- V3: decisions ---

    @Test
    void flywayAppliedV3() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '3' AND success", Integer.class))
                .isEqualTo(1);
    }

    private void insertDecidedRow(String status, String reason) {
        jdbc.update("""
                INSERT INTO bets (id, user_id, match_id, selection, stake, odds, status, rejection_reason, created_at)
                VALUES (?, ?, ?, '1', 50, 2.10, ?, ?, now())""",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status, reason);
    }

    @Test
    void decidedRowsAreAccepted() {
        insertDecidedRow("ACCEPTED", null);
        insertDecidedRow("REJECTED", "INSUFFICIENT_FUNDS");
        insertDecidedRow("REJECTED", "WALLET_NOT_FOUND");

        assertThat(count("bets")).isEqualTo(3);
    }

    @Test
    void checkRejectsRejectedBetWithoutReason() {
        assertThatThrownBy(() -> insertDecidedRow("REJECTED", null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_reason_iff_rejected");
    }

    @Test
    void checkRejectsReasonOnANonRejectedBet() {
        assertThatThrownBy(() -> insertDecidedRow("ACCEPTED", "INSUFFICIENT_FUNDS"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_reason_iff_rejected");
        assertThatThrownBy(() -> insertDecidedRow("PENDING", "WALLET_NOT_FOUND"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_reason_iff_rejected");
    }

    @Test
    void checkRejectsUnknownReason() {
        assertThatThrownBy(() -> insertDecidedRow("REJECTED", "NO_MONEY"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("bets_rejection_reason_check");
    }

    @Test
    void checkRejectsSentOutboxRowWithoutSentAt() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO outbox (id, aggregate_id, topic, message_key, payload, status, created_at, sent_at)
                VALUES (?, ?, 'bet.placed', 'k', '{}', 'SENT', now(), NULL)""", UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("sent_at_when_sent");
    }

    @Test
    void checkRejectsPendingOutboxRowWithSentAt() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO outbox (id, aggregate_id, topic, message_key, payload, status, created_at, sent_at)
                VALUES (?, ?, 'bet.placed', 'k', '{}', 'PENDING', now(), now())""",
                UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("sent_at_when_sent");
    }

    // --- Adapter ---

    @Test
    void addStoresBetAndPendingOutboxRecord() {
        UUID betId = UUID.randomUUID();
        Bet bet = bet(betId, UUID.randomUUID(), "2026-12-02T12:00:00.123456Z");

        placedBets.add(bet);

        assertThat(count("bets")).isEqualTo(1);
        assertThat(count("outbox")).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox");
        assertThat(row.get("aggregate_id")).isEqualTo(betId);
        assertThat(row.get("topic")).isEqualTo("bet.placed");
        assertThat(row.get("message_key")).isEqualTo(betId.toString());
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("sent_at")).isNull();

        BetPlacedEvent event = EventJson.read((String) row.get("payload"), BetPlacedEvent.class);
        assertThat(event.eventId()).isEqualTo(row.get("id"));
        assertThat(event.betId()).isEqualTo(betId);
        assertThat(event.userId()).isEqualTo(bet.userId());
        assertThat(event.matchId()).isEqualTo(bet.matchId());
        assertThat(event.selection()).isEqualTo("1");
        assertThat(event.stake()).isEqualTo(new BigDecimal("50.00"));
        assertThat(event.odds()).isEqualTo(new BigDecimal("2.10"));
        assertThat(event.occurredAt()).isEqualTo(bet.createdAt());
    }

    @Test
    void storedBetReadsBackEqual() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00.123456Z");
        placedBets.add(bet);

        Bet found = placedBets.findById(bet.id()).orElseThrow();

        assertThat(found).usingRecursiveComparison().isEqualTo(bet);
        assertThat(placedBets.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void duplicateIdIsReportedAndWritesNothing() {
        UUID betId = UUID.randomUUID();
        placedBets.add(bet(betId, UUID.randomUUID(), "2026-12-02T12:00:00Z"));

        Bet again = bet(betId, UUID.randomUUID(), "2026-12-02T12:05:00Z");
        assertThatThrownBy(() -> placedBets.add(again))
                .isInstanceOfSatisfying(BetAlreadyExistsException.class, e -> assertThat(e.betId()).isEqualTo(betId));

        assertThat(count("bets")).isEqualTo(1);
        assertThat(count("outbox")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT created_at FROM bets", java.sql.Timestamp.class).toInstant())
                .as("the stored bet is not overwritten").isEqualTo(Instant.parse("2026-12-02T12:00:00Z"));
    }

    @Test
    void userBetsAreNewestFirstThenById() {
        UUID user = UUID.randomUUID();
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID newest = UUID.randomUUID();
        placedBets.add(bet(low, user, "2026-12-02T12:00:00Z"));
        placedBets.add(bet(newest, user, "2026-12-02T13:00:00Z"));
        placedBets.add(bet(high, user, "2026-12-02T12:00:00Z"));
        placedBets.add(bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T14:00:00Z"));

        assertThat(placedBets.findByUser(user)).extracting(Bet::id).containsExactly(newest, high, low);
        assertThat(placedBets.findByUser(UUID.randomUUID())).isEmpty();
    }

    // --- Relay locking ---

    @Test
    void lockedPendingRecordsAreSkippedByASecondTransaction() throws Exception {
        for (int i = 1; i <= 3; i++) {
            placedBets.add(bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:0" + i + "Z"));
        }
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        CompletableFuture<List<UUID>> first = CompletableFuture.supplyAsync(() -> transaction.execute(status -> {
            List<UUID> ids = outbox.lockPending(2).stream().map(OutboxEntity::getId).toList();
            locked.countDown();
            await(release);
            return ids;
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        List<UUID> second = transaction.execute(status ->
                outbox.lockPending(100).stream().map(OutboxEntity::getId).toList());
        release.countDown();
        List<UUID> firstIds = first.get(10, TimeUnit.SECONDS);

        assertThat(firstIds).hasSize(2);
        assertThat(second).hasSize(1).doesNotContainAnyElementsOf(firstIds);
        List<UUID> oldestFirst = jdbc.queryForList("SELECT id FROM outbox ORDER BY created_at, id", UUID.class);
        assertThat(firstIds).containsExactlyElementsOf(oldestFirst.subList(0, 2));
    }

    @Test
    void sentRecordsAreNotPending() {
        placedBets.add(bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z"));
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                outbox.lockPending(10).forEach(r -> r.markSent(Instant.parse("2026-12-02T12:00:01Z"))));

        assertThat(jdbc.queryForObject("SELECT status FROM outbox", String.class)).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("SELECT sent_at IS NOT NULL FROM outbox", Boolean.class)).isTrue();
        List<OutboxEntity> pending = new TransactionTemplate(transactionManager)
                .execute(status -> outbox.lockPending(10));
        assertThat(pending).isEmpty();
    }

    // --- Decisions: status update and bet.accepted ---

    @Test
    void acceptedUpdateWritesOneBetAcceptedRowKeyedByMatchId() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z");
        placedBets.add(bet);

        transactions.inTransaction(() -> {
            Bet accepted = placedBets.findById(bet.id()).orElseThrow().accept();
            placedBets.updateStatus(accepted);
            acceptedBets.record(accepted);
            return null;
        });

        assertThat(placedBets.findById(bet.id()).orElseThrow().status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(jdbc.queryForObject("SELECT version FROM bets", Long.class)).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox WHERE topic = 'bet.accepted'");
        assertThat(row.get("aggregate_id")).isEqualTo(bet.id());
        assertThat(row.get("message_key")).isEqualTo(bet.matchId().toString());
        assertThat(row.get("status")).isEqualTo("PENDING");
        BetAcceptedEvent event = EventJson.read((String) row.get("payload"), BetAcceptedEvent.class);
        assertThat(event.eventId()).isEqualTo(row.get("id"));
        assertThat(event.betId()).isEqualTo(bet.id());
        assertThat(event.userId()).isEqualTo(bet.userId());
        assertThat(event.matchId()).isEqualTo(bet.matchId());
        assertThat(event.selection()).isEqualTo("1");
        assertThat(event.stake()).isEqualTo(new BigDecimal("50.00"));
        assertThat(event.odds()).isEqualTo(new BigDecimal("2.10"));
        assertThat(event.occurredAt()).isEqualTo(NOW);
        assertThat(count("outbox")).as("bet.placed + bet.accepted").isEqualTo(2);
    }

    // --- V4: settlement ---

    @Test
    void flywayAppliedV4() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '4' AND success", Integer.class))
                .isEqualTo(1);
    }

    private void insertSettledRow(String status, String payout) {
        jdbc.update("""
                INSERT INTO bets (id, user_id, match_id, selection, stake, odds, status, payout, created_at)
                VALUES (?, ?, ?, '1', 50, 2.10, ?, ?::numeric, now())""",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), status, payout);
    }

    @Test
    void settledRowsAreAccepted() {
        insertSettledRow("WON", "105.00");
        insertSettledRow("LOST", "0.00");

        assertThat(count("bets")).isEqualTo(2);
    }

    @Test
    void checkRejectsSettledBetWithoutPayout() {
        assertThatThrownBy(() -> insertSettledRow("WON", null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_payout_iff_settled");
        assertThatThrownBy(() -> insertSettledRow("LOST", null))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("bets_payout_iff_settled");
    }

    @Test
    void checkRejectsPayoutOnAnUnsettledBet() {
        // Violates both bets_payout_iff_settled and bets_payout_fits_outcome; PostgreSQL names the first it checks.
        assertThatThrownBy(() -> insertSettledRow("ACCEPTED", "10.00"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageMatching("(?s).*bets_payout_(iff_settled|fits_outcome).*");
    }

    @Test
    void checkRejectsPayoutNotFittingTheOutcome() {
        assertThatThrownBy(() -> insertSettledRow("WON", "0.00"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("bets_payout_fits_outcome");
        assertThatThrownBy(() -> insertSettledRow("LOST", "5.00"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("bets_payout_fits_outcome");
    }

    @Test
    void wonUpdateStoresThePayoutAndWritesNoOutboxRow() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z");
        placedBets.add(bet);
        Bet accepted = bet.accept();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> placedBets.updateStatus(accepted));
        jdbc.update("TRUNCATE outbox");

        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> placedBets.updateStatus(accepted.settle(BetOutcome.WON, new BigDecimal("105"))));

        Bet stored = placedBets.findById(bet.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(BetStatus.WON);
        assertThat(stored.payout()).contains(new BigDecimal("105.00"));
        assertThat(jdbc.queryForObject("SELECT payout::text FROM bets", String.class)).isEqualTo("105.00");
        assertThat(count("outbox")).isZero();
    }

    @Test
    void lostUpdateStoresZeroPayout() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z");
        placedBets.add(bet);
        Bet accepted = bet.accept();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> placedBets.updateStatus(accepted));

        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> placedBets.updateStatus(accepted.settle(BetOutcome.LOST, BigDecimal.ZERO)));

        Bet stored = placedBets.findById(bet.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(BetStatus.LOST);
        assertThat(stored.payout()).contains(new BigDecimal("0.00"));
    }

    @Test
    void rejectedUpdateStoresTheReason() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z");
        placedBets.add(bet);

        placedBets.updateStatus(bet.reject(RejectionReason.INSUFFICIENT_FUNDS));

        Bet stored = placedBets.findById(bet.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(BetStatus.REJECTED);
        assertThat(stored.rejectionReason()).contains(RejectionReason.INSUFFICIENT_FUNDS);
        assertThat(jdbc.queryForObject("SELECT rejection_reason FROM bets", String.class))
                .isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void failureInsideTheTransactionLeavesTheBetPending() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z");
        placedBets.add(bet);

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            Bet accepted = placedBets.findById(bet.id()).orElseThrow().accept();
            placedBets.updateStatus(accepted);
            acceptedBets.record(accepted);
            throw new IllegalStateException("boom");
        })).hasMessage("boom");

        assertThat(placedBets.findById(bet.id()).orElseThrow().status()).isEqualTo(BetStatus.PENDING);
        assertThat(count("outbox")).as("only bet.placed").isEqualTo(1);
    }

    @Test
    void staleVersionFails() {
        Bet bet = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z");
        placedBets.add(bet);

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            Bet read = placedBets.findById(bet.id()).orElseThrow();
            // another decision commits on its own thread (own connection) after our read
            Thread other = new Thread(() -> jdbc.update(
                    "UPDATE bets SET status = 'REJECTED', rejection_reason = 'WALLET_NOT_FOUND', "
                            + "version = version + 1 WHERE id = ?", bet.id()));
            other.start();
            joinQuietly(other);
            placedBets.updateStatus(read.accept());
            return null;
        })).isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(placedBets.findById(bet.id()).orElseThrow().status()).isEqualTo(BetStatus.REJECTED);
    }

    @Test
    void acceptedBetsOutsideATransactionAreRefused() {
        Bet accepted = bet(UUID.randomUUID(), UUID.randomUUID(), "2026-12-02T12:00:00Z").accept();

        assertThatThrownBy(() -> acceptedBets.record(accepted))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join(10_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
