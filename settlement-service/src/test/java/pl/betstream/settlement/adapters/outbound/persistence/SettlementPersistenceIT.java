package pl.betstream.settlement.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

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
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.IllegalTransactionStateException;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.settlement.TestcontainersConfiguration;
import pl.betstream.settlement.adapters.outbound.outbox.OutboxSettlementAnnouncements;
import pl.betstream.settlement.adapters.outbound.outbox.OutboxTraceContext;
import pl.betstream.settlement.application.RecordAcceptedBetService;
import pl.betstream.settlement.application.SettleMatchService;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Outcome;
import pl.betstream.settlement.domain.Settlement;

/**
 * Flyway V1 and the settlement adapters against PostgreSQL. Not wrapped in a test transaction:
 * every call commits (or rolls back) on its own, like in production; tables are emptied before each test.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TestcontainersConfiguration.Postgres.class, JpaMatches.class, JpaAcceptedBets.class, JpaSettlements.class,
        SpringTransactions.class, OutboxSettlementAnnouncements.class, OutboxTraceContext.class,
        JdbcProcessedEvents.class,
        SettlementPersistenceIT.Services.class})
class SettlementPersistenceIT {

    @Autowired
    private JdbcTemplate jdbc;

    private static final Instant ACCEPTED = Instant.parse("2026-12-03T12:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-03T14:00:00Z");

    @TestConfiguration(proxyBeanMethods = false)
    static class Services {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        SettleMatchService settleMatchService(JpaMatches matches, JpaSettlements settlements,
                OutboxSettlementAnnouncements announcements, JdbcProcessedEvents processedEvents,
                SpringTransactions transactions, Clock clock) {
            return new SettleMatchService(matches, settlements, announcements, processedEvents, transactions, clock);
        }

        @Bean
        RecordAcceptedBetService recordAcceptedBetService(JpaMatches matches, JpaAcceptedBets acceptedBets,
                JpaSettlements settlements, OutboxSettlementAnnouncements announcements,
                JdbcProcessedEvents processedEvents, SpringTransactions transactions, Clock clock) {
            return new RecordAcceptedBetService(matches, acceptedBets, settlements, announcements, processedEvents,
                    transactions, clock);
        }
    }

    @MockitoSpyBean
    private SpringDataOutboxRepository outbox;

    @Autowired
    private SettleMatchService settleMatch;

    @Autowired
    private RecordAcceptedBetService recordAcceptedBet;

    @Autowired
    private JpaMatches matches;

    @Autowired
    private JpaAcceptedBets acceptedBets;

    @Autowired
    private JpaSettlements settlements;

    @Autowired
    private SpringTransactions transactions;

    private static AcceptedBet bet(UUID matchId, String selection, Instant acceptedAt) {
        return new AcceptedBet(UUID.randomUUID(), UUID.randomUUID(), matchId, selection, new BigDecimal("50"),
                new BigDecimal("2.10"), acceptedAt);
    }

    @BeforeEach
    void emptyTables() {
        jdbc.update("TRUNCATE settlements, accepted_bets, matches, outbox, processed_events");
    }

    private UUID insertAcceptedBet() {
        UUID betId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO accepted_bets (bet_id, user_id, match_id, selection, stake, odds, accepted_at)
                VALUES (?, ?, ?, '1', 50.00, 2.10, now())""", betId, UUID.randomUUID(), UUID.randomUUID());
        return betId;
    }

    private void insertSettlement(UUID betId, String outcome, String payout) {
        jdbc.update("""
                INSERT INTO settlements (bet_id, user_id, match_id, outcome, payout, settled_at)
                VALUES (?, ?, ?, ?, ?::numeric, now())""", betId, UUID.randomUUID(), UUID.randomUUID(), outcome,
                payout);
    }

    // --- Schema (task 3.2) ---

    @Test
    void flywayAppliedV1ToV3() {
        String version = jdbc.queryForObject(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1",
                String.class);

        assertThat(version).isEqualTo("3");
        assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'outbox' AND column_name = 'trace_context'", String.class)).isEqualTo("YES");
        assertThat(jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'", String.class))
                .contains("matches", "accepted_bets", "settlements", "outbox", "processed_events");
    }

    @Test
    void sameEventIdIsAppliedOnce() {
        UUID matchId = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        recordAcceptedBet.accepted(UUID.randomUUID(), bet(matchId, "1", ACCEPTED));
        settleMatch.finished(event, matchId, "1");

        assertThat(settleMatch.finished(event, matchId, "1").duplicateEvent()).isTrue();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM settlements WHERE match_id = ?", Integer.class, matchId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class,
                event)).isEqualTo(1);
    }

    @Test
    void validSettlementsAreStored() {
        insertSettlement(insertAcceptedBet(), "WON", "105.00");
        insertSettlement(insertAcceptedBet(), "LOST", "0.00");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM settlements", Integer.class)).isEqualTo(2);
    }

    @Test
    void wonWithZeroPayoutIsRejected() {
        UUID betId = insertAcceptedBet();

        assertThatThrownBy(() -> insertSettlement(betId, "WON", "0.00"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("payout_matches_outcome");
    }

    @Test
    void lostWithPayoutIsRejected() {
        UUID betId = insertAcceptedBet();

        assertThatThrownBy(() -> insertSettlement(betId, "LOST", "10.00"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("payout_matches_outcome");
    }

    @Test
    void secondSettlementOfABetIsRejected() {
        UUID betId = insertAcceptedBet();
        insertSettlement(betId, "WON", "105.00");

        assertThatThrownBy(() -> insertSettlement(betId, "LOST", "0.00"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("settlements_pkey");
    }

    @Test
    void settlementOfAnUnknownBetIsRejected() {
        assertThatThrownBy(() -> insertSettlement(UUID.randomUUID(), "LOST", "0.00"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void settlementsCannotBeUpdatedOrDeleted() {
        UUID betId = insertAcceptedBet();
        insertSettlement(betId, "WON", "105.00");

        assertThatThrownBy(() -> jdbc.update("UPDATE settlements SET payout = 1000.00 WHERE bet_id = ?", betId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM settlements WHERE bet_id = ?", betId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThat(jdbc.queryForObject("SELECT payout FROM settlements WHERE bet_id = ?", String.class, betId))
                .isEqualTo("105.00");
    }

    @Test
    void matchResultOnlyWithFinishTime() {
        UUID matchId = UUID.randomUUID();

        assertThatThrownBy(() -> jdbc.update("INSERT INTO matches (match_id, result) VALUES (?, '1')", matchId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("result_iff_finished");
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO matches (match_id, result, finished_at) VALUES (?, '3', now())", matchId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void invalidAcceptedBetsAreRejected() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO accepted_bets (bet_id, user_id, match_id, selection, stake, odds, accepted_at)
                VALUES (?, ?, ?, '1', 0.00, 2.10, now())""", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO accepted_bets (bet_id, user_id, match_id, selection, stake, odds, accepted_at)
                VALUES (?, ?, ?, '1', 10.00, 1.00, now())""", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // --- Adapters (task 3.3) ---

    @Test
    void acceptedBetIsStoredOnceAndReadBack() {
        AcceptedBet bet = bet(UUID.randomUUID(), "X", ACCEPTED);
        AcceptedBet sameIdOtherValues = new AcceptedBet(bet.betId(), bet.userId(), bet.matchId(), "2",
                new BigDecimal("99"), new BigDecimal("9.99"), NOW);

        assertThat(acceptedBets.addIfMissing(bet)).isTrue();
        assertThat(acceptedBets.addIfMissing(sameIdOtherValues)).isFalse();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM accepted_bets", Integer.class)).isEqualTo(1);
        assertThat(acceptedBets.find(bet.betId())).contains(bet);
        assertThat(acceptedBets.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void findUnsettledReturnsOnlyTheMatchsUnsettledBetsOldestFirst() {
        UUID matchId = UUID.randomUUID();
        AcceptedBet later = bet(matchId, "1", ACCEPTED.plusSeconds(60));
        AcceptedBet earlier = bet(matchId, "2", ACCEPTED);
        AcceptedBet settled = bet(matchId, "X", ACCEPTED.minusSeconds(60));
        AcceptedBet otherMatch = bet(UUID.randomUUID(), "1", ACCEPTED);
        List.of(later, earlier, settled, otherMatch).forEach(acceptedBets::addIfMissing);
        settlements.add(settled.settle("1", NOW));

        assertThat(settlements.findUnsettled(matchId)).containsExactly(earlier, later);
        assertThat(settlements.isSettled(settled.betId())).isTrue();
        assertThat(settlements.isSettled(earlier.betId())).isFalse();
    }

    @Test
    void settlementIsStoredWithScaleTwoPayout() {
        AcceptedBet bet = bet(UUID.randomUUID(), "1", ACCEPTED);
        acceptedBets.addIfMissing(bet);

        settlements.add(bet.settle("1", NOW));

        assertThat(jdbc.queryForMap("SELECT outcome, payout::text AS payout, user_id FROM settlements"))
                .containsEntry("outcome", "WON")
                .containsEntry("payout", "105.00")
                .containsEntry("user_id", bet.userId());
    }

    @Test
    void secondSettlementThroughTheAdapterFailsAndChangesNothing() {
        AcceptedBet bet = bet(UUID.randomUUID(), "1", ACCEPTED);
        acceptedBets.addIfMissing(bet);
        settlements.add(bet.settle("1", NOW));

        assertThatThrownBy(() -> settlements.add(
                new Settlement(bet.betId(), bet.userId(), bet.matchId(), Outcome.LOST, BigDecimal.ZERO, NOW)))
                .hasMessageContaining("settlements_pkey");
        assertThat(jdbc.queryForObject("SELECT outcome FROM settlements", String.class)).isEqualTo("WON");
    }

    @Test
    void lockCreatesTheMatchAndReturnsItsResultOnceRecorded() {
        UUID matchId = UUID.randomUUID();

        assertThat(transactions.inTransaction(() -> matches.lock(matchId))).isEmpty();
        assertThat(transactions.inTransaction(() -> matches.lock(matchId))).isEmpty();
        transactions.inTransaction(() -> {
            matches.lock(matchId);
            matches.recordResult(matchId, "X", NOW);
            return null;
        });

        assertThat(transactions.inTransaction(() -> matches.lock(matchId))).contains("X");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM matches", Integer.class)).isEqualTo(1);
    }

    @Test
    void secondResultIsRefused() {
        UUID matchId = UUID.randomUUID();
        transactions.inTransaction(() -> {
            matches.lock(matchId);
            matches.recordResult(matchId, "1", NOW);
            return null;
        });

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            matches.lock(matchId);
            matches.recordResult(matchId, "2", NOW);
            return null;
        })).isInstanceOf(IllegalStateException.class);
        assertThat(transactions.inTransaction(() -> matches.lock(matchId))).contains("1");
    }

    @Test
    void lockRequiresATransaction() {
        assertThatThrownBy(() -> matches.lock(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void lockBlocksASecondTransactionOnTheSameMatchUntilTheFirstEnds() throws Exception {
        UUID matchId = UUID.randomUUID();
        UUID otherMatchId = UUID.randomUUID();
        // The row exists and is committed, as after a match's first event: only the row lock serializes.
        transactions.inTransaction(() -> matches.lock(matchId));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> transactions.inTransaction(() -> {
            matches.lock(matchId);
            locked.countDown();
            await(release);
            matches.recordResult(matchId, "2", NOW);
            return null;
        }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Optional<String>> waiter =
                CompletableFuture.supplyAsync(() -> transactions.inTransaction(() -> matches.lock(matchId)));
        // Another match is not blocked.
        assertThat(CompletableFuture.supplyAsync(() -> transactions.inTransaction(() -> matches.lock(otherMatchId)))
                .get(10, TimeUnit.SECONDS)).isEmpty();
        assertThatThrownBy(() -> waiter.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
        // The waiter sees the result committed by the holder.
        assertThat(waiter.get(10, TimeUnit.SECONDS)).contains("2");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // --- Settlement and outbox (task 4.2) ---

    @Test
    void settlementWritesOnePendingOutboxRowKeyedByBetId() {
        UUID matchId = UUID.randomUUID();
        AcceptedBet bet = bet(matchId, "1", ACCEPTED);
        recordAcceptedBet.accepted(UUID.randomUUID(), bet);

        settleMatch.finished(UUID.randomUUID(), matchId, "1");

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM outbox");
        assertThat(row).containsEntry("aggregate_id", bet.betId())
                .containsEntry("topic", "bet.settled")
                .containsEntry("message_key", bet.betId().toString())
                .containsEntry("status", "PENDING")
                .containsEntry("trace_context", null);
        BetSettledEvent event = EventJson.read((String) row.get("payload"), BetSettledEvent.class);
        assertThat(event.eventId()).isEqualTo(row.get("id"));
        assertThat(event.betId()).isEqualTo(bet.betId());
        assertThat(event.userId()).isEqualTo(bet.userId());
        assertThat(event.matchId()).isEqualTo(matchId);
        assertThat(event.outcome()).isEqualTo(BetOutcome.WON);
        assertThat(event.payout()).isEqualTo(new BigDecimal("105.00"));
        assertThat(event.occurredAt()).isEqualTo(NOW);
        assertThat(jdbc.queryForObject("SELECT result FROM matches WHERE match_id = ?", String.class, matchId))
                .isEqualTo("1");
    }

    @Test
    void outboxFailureRollsBackAllSettlementsOfTheMatch() {
        UUID matchId = UUID.randomUUID();
        AcceptedBet first = bet(matchId, "1", ACCEPTED);
        AcceptedBet second = bet(matchId, "2", ACCEPTED.plusSeconds(1));
        recordAcceptedBet.accepted(UUID.randomUUID(), first);
        recordAcceptedBet.accepted(UUID.randomUUID(), second);
        // The first announcement is stored, the second fails: nothing of the match may remain.
        doThrow(new QueryTimeoutException("outbox unavailable")).when(outbox)
                .save(argThat(row -> row != null && second.betId().equals(row.aggregateId())));

        assertThatThrownBy(() -> settleMatch.finished(UUID.randomUUID(), matchId, "1")).isInstanceOf(QueryTimeoutException.class);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM settlements", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT result FROM matches WHERE match_id = ?", String.class, matchId))
                .isNull();

        // Processed again later.
        reset(outbox);
        assertThat(settleMatch.finished(UUID.randomUUID(), matchId, "1").settled()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox", Integer.class)).isEqualTo(2);
    }

    @Test
    void lateBetIsSettledWithItsAnnouncement() {
        UUID matchId = UUID.randomUUID();
        settleMatch.finished(UUID.randomUUID(), matchId, "2");

        recordAcceptedBet.accepted(UUID.randomUUID(), bet(matchId, "1", ACCEPTED));

        assertThat(jdbc.queryForObject("SELECT outcome FROM settlements", String.class)).isEqualTo("LOST");
        assertThat(EventJson.read(jdbc.queryForObject("SELECT payload FROM outbox", String.class),
                BetSettledEvent.class).payout()).isEqualTo(new BigDecimal("0.00"));
    }

    // --- Reordering race (task 4.3, spec "Concurrent finish and acceptance") ---

    @Test
    void concurrentFinishAndAcceptanceSettleEachBetExactlyOnce() throws Exception {
        int rounds = 50;
        for (int round = 0; round < rounds; round++) {
            UUID matchId = UUID.randomUUID();
            // An earlier bet already created the match's row (committed), as in production.
            recordAcceptedBet.accepted(UUID.randomUUID(), bet(matchId, "X", ACCEPTED.minusSeconds(60)));
            AcceptedBet bet = bet(matchId, round % 2 == 0 ? "1" : "2", ACCEPTED);
            CyclicBarrier start = new CyclicBarrier(2);

            CompletableFuture<?> finish = CompletableFuture.runAsync(() -> {
                awaitBarrier(start);
                settleMatch.finished(UUID.randomUUID(), matchId, "1");
            });
            CompletableFuture<?> accept = CompletableFuture.runAsync(() -> {
                awaitBarrier(start);
                recordAcceptedBet.accepted(UUID.randomUUID(), bet);
            });
            CompletableFuture.allOf(finish, accept).get(30, TimeUnit.SECONDS);

            assertThat(jdbc.queryForObject("SELECT count(*) FROM settlements WHERE bet_id = ?", Integer.class,
                    bet.betId())).as("settlements of bet in round %d", round).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox WHERE aggregate_id = ?", Integer.class,
                    bet.betId())).as("announcements of bet in round %d", round).isEqualTo(1);
        }
        // Each round: the earlier bet (lost, result 1) and the raced bet.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM settlements", Integer.class)).isEqualTo(2 * rounds);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM settlements WHERE outcome = 'WON'", Integer.class))
                .isEqualTo(rounds / 2);
    }

    private static void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
