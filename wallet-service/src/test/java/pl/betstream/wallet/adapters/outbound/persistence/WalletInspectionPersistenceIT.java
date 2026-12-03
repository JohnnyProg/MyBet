package pl.betstream.wallet.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.wallet.TestcontainersConfiguration;
import pl.betstream.wallet.application.port.out.OutboxRecordView;
import pl.betstream.wallet.application.port.out.OutboxState;
import pl.betstream.wallet.application.port.out.WalletSummary;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;

/** The read-only inspection queries (Stage 5b) against PostgreSQL: order, limits, filters. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TestcontainersConfiguration.Postgres.class, JpaLedger.class, JpaWalletDirectory.class,
        JpaOutboxRecords.class})
class WalletInspectionPersistenceIT {

    @Autowired
    private JpaLedger ledger;

    @Autowired
    private JpaWalletDirectory walletDirectory;

    @Autowired
    private JpaOutboxRecords outboxRecords;

    @Autowired
    private SpringDataOutboxRepository outbox;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("TRUNCATE wallets, transactions, outbox");
    }

    private UUID insertWallet(String createdAt) {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO wallets (user_id, available, reserved, created_at) VALUES (?, 70, 30, ?::timestamptz)",
                userId, createdAt);
        return userId;
    }

    // --- Ledger ---

    @Test
    void ledgerEntriesNewestFirstForOneWalletOnly() {
        UUID user = insertWallet("2026-12-03T09:00:00Z");
        UUID other = insertWallet("2026-12-03T09:00:00Z");
        UUID bet = UUID.randomUUID();
        ledger.append(LedgerEntry.deposit(UUID.randomUUID(), user, new BigDecimal("100"),
                Instant.parse("2026-12-03T10:00:00Z")));
        ledger.append(LedgerEntry.reservation(UUID.randomUUID(), user, bet, new BigDecimal("30"),
                Instant.parse("2026-12-03T10:01:00Z")));
        ledger.append(LedgerEntry.deposit(UUID.randomUUID(), other, new BigDecimal("5"),
                Instant.parse("2026-12-03T10:02:00Z")));

        List<LedgerEntry> entries = ledger.entriesOf(user, 100);

        assertThat(entries).extracting(LedgerEntry::type)
                .containsExactly(LedgerEntryType.RESERVE, LedgerEntryType.DEPOSIT);
        assertThat(entries.get(0).betId()).contains(bet);
        assertThat(entries.get(0).amount()).isEqualByComparingTo("30.00");
        assertThat(entries.get(1).betId()).isEqualTo(Optional.empty());
    }

    @Test
    void ledgerLimitKeepsTheNewest() {
        UUID user = insertWallet("2026-12-03T09:00:00Z");
        for (int i = 0; i < 5; i++) {
            ledger.append(LedgerEntry.deposit(UUID.randomUUID(), user, new BigDecimal(i + 1),
                    Instant.parse("2026-12-03T10:00:0" + i + "Z")));
        }

        assertThat(ledger.entriesOf(user, 2)).extracting(LedgerEntry::createdAt)
                .containsExactly(Instant.parse("2026-12-03T10:00:04Z"), Instant.parse("2026-12-03T10:00:03Z"));
    }

    // --- Wallet directory ---

    @Test
    void walletsNewestFirstWithBalances() {
        UUID a = insertWallet("2026-12-03T09:00:00Z");
        UUID b = insertWallet("2026-12-03T09:05:00Z");

        List<WalletSummary> found = walletDirectory.findRecent(100);

        assertThat(found).extracting(WalletSummary::userId).containsExactly(b, a);
        assertThat(found.get(0).available()).isEqualByComparingTo("70.00");
        assertThat(found.get(0).reserved()).isEqualByComparingTo("30.00");
        assertThat(found.get(0).createdAt()).isEqualTo(Instant.parse("2026-12-03T09:05:00Z"));
    }

    @Test
    void walletLimitKeepsTheNewest() {
        insertWallet("2026-12-03T09:00:00Z");
        UUID newest = insertWallet("2026-12-03T09:10:00Z");
        insertWallet("2026-12-03T09:05:00Z");

        assertThat(walletDirectory.findRecent(1)).extracting(WalletSummary::userId).containsExactly(newest);
    }

    @Test
    void noWallets() {
        assertThat(walletDirectory.findRecent(100)).isEmpty();
    }

    // --- Outbox ---

    private OutboxEntity storeOutbox(String createdAt, boolean sent) {
        UUID id = UUID.randomUUID();
        UUID bet = UUID.randomUUID();
        OutboxEntity row = OutboxEntity.pending(id, bet, "wallet.funds-reserved", bet.toString(),
                "{\"eventId\":\"" + id + "\"}", Instant.parse(createdAt), null);
        if (sent) {
            row.markSent(Instant.parse(createdAt).plusSeconds(1));
        }
        return outbox.save(row);
    }

    @Test
    void outboxNewestFirstWithAllFields() {
        OutboxEntity older = storeOutbox("2026-12-03T10:00:00Z", true);
        OutboxEntity newer = storeOutbox("2026-12-03T10:00:05Z", false);

        List<OutboxRecordView> found = outboxRecords.findRecent(Optional.empty(), 50);

        assertThat(found).extracting(OutboxRecordView::id).containsExactly(newer.getId(), older.getId());
        assertThat(found.get(0).status()).isEqualTo(OutboxState.PENDING);
        assertThat(found.get(0).sentAt()).isNull();
        assertThat(found.get(0).payload()).isEqualTo(newer.payload());
        assertThat(found.get(0).messageKey()).isEqualTo(newer.messageKey());
        assertThat(found.get(1).status()).isEqualTo(OutboxState.SENT);
        assertThat(found.get(1).sentAt()).isEqualTo(Instant.parse("2026-12-03T10:00:01Z"));
    }

    @Test
    void outboxStoresTheTraceContextOrNull() {
        UUID traced = UUID.randomUUID();
        String context = "{\"traceparent\":\"00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01\"}";
        outbox.saveAndFlush(OutboxEntity.pending(traced, UUID.randomUUID(), "wallet.funds-reserved", "k", "{}",
                Instant.parse("2026-12-03T10:00:00Z"), context));
        OutboxEntity untraced = storeOutbox("2026-12-03T10:00:01Z", false);

        assertThat(outbox.findById(traced)).get().extracting(OutboxEntity::traceContext).isEqualTo(context);
        assertThat(outbox.findById(untraced.getId())).get().extracting(OutboxEntity::traceContext).isNull();
    }

    @Test
    void outboxLimitAndStatusFilter() {
        OutboxEntity sent = storeOutbox("2026-12-03T10:00:00Z", true);
        OutboxEntity pending1 = storeOutbox("2026-12-03T10:00:01Z", false);
        OutboxEntity pending2 = storeOutbox("2026-12-03T10:00:02Z", false);

        assertThat(outboxRecords.findRecent(Optional.empty(), 2)).extracting(OutboxRecordView::id)
                .containsExactly(pending2.getId(), pending1.getId());
        assertThat(outboxRecords.findRecent(Optional.of(OutboxState.PENDING), 50)).extracting(OutboxRecordView::id)
                .containsExactly(pending2.getId(), pending1.getId());
        assertThat(outboxRecords.findRecent(Optional.of(OutboxState.SENT), 50)).extracting(OutboxRecordView::id)
                .containsExactly(sent.getId());
    }
}
