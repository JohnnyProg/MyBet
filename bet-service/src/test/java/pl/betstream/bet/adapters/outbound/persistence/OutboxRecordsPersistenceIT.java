package pl.betstream.bet.adapters.outbound.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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
import pl.betstream.bet.TestcontainersConfiguration;
import pl.betstream.bet.application.port.out.OutboxRecordView;
import pl.betstream.bet.application.port.out.OutboxState;

/** {@link JpaOutboxRecords} against PostgreSQL: order, limit and status filter of the inspection reads. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({TestcontainersConfiguration.Postgres.class, JpaOutboxRecords.class})
class OutboxRecordsPersistenceIT {

    @Autowired
    private JpaOutboxRecords records;

    @Autowired
    private SpringDataOutboxRepository outbox;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.update("TRUNCATE bets, outbox");
    }

    private OutboxEntity store(String createdAt, boolean sent) {
        UUID id = UUID.randomUUID();
        OutboxEntity row = OutboxEntity.pending(id, UUID.randomUUID(), "bet.placed", id.toString(),
                "{\"eventId\":\"" + id + "\"}", Instant.parse(createdAt), null);
        if (sent) {
            row.markSent(Instant.parse(createdAt).plusSeconds(1));
        }
        return outbox.save(row);
    }

    @Test
    void newestFirstWithAllFields() {
        OutboxEntity older = store("2026-12-03T10:00:00Z", true);
        OutboxEntity newer = store("2026-12-03T10:00:05Z", false);

        List<OutboxRecordView> found = records.findRecent(Optional.empty(), 50);

        assertThat(found).extracting(OutboxRecordView::id).containsExactly(newer.getId(), older.getId());
        OutboxRecordView pending = found.get(0);
        assertThat(pending.status()).isEqualTo(OutboxState.PENDING);
        assertThat(pending.sentAt()).isNull();
        assertThat(pending.topic()).isEqualTo("bet.placed");
        assertThat(pending.messageKey()).isEqualTo(newer.messageKey());
        assertThat(pending.aggregateId()).isEqualTo(newer.aggregateId());
        assertThat(pending.payload()).isEqualTo(newer.payload());
        assertThat(found.get(1).status()).isEqualTo(OutboxState.SENT);
        assertThat(found.get(1).sentAt()).isEqualTo(Instant.parse("2026-12-03T10:00:01Z"));
    }

    @Test
    void limitKeepsTheNewest() {
        for (int i = 0; i < 5; i++) {
            store("2026-12-03T10:00:0" + i + "Z", false);
        }

        List<OutboxRecordView> found = records.findRecent(Optional.empty(), 2);

        assertThat(found).extracting(OutboxRecordView::createdAt)
                .containsExactly(Instant.parse("2026-12-03T10:00:04Z"), Instant.parse("2026-12-03T10:00:03Z"));
    }

    @Test
    void storesTheTraceContextOrNull() {
        UUID traced = UUID.randomUUID();
        String context = "{\"traceparent\":\"00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01\"}";
        outbox.saveAndFlush(OutboxEntity.pending(traced, UUID.randomUUID(), "bet.placed", "k", "{}",
                Instant.parse("2026-12-03T10:00:00Z"), context));
        OutboxEntity untraced = store("2026-12-03T10:00:01Z", false);

        assertThat(jdbc.queryForObject("SELECT trace_context FROM outbox WHERE id = ?", String.class, traced))
                .isEqualTo(context);
        assertThat(jdbc.queryForObject("SELECT trace_context FROM outbox WHERE id = ?", String.class,
                untraced.getId())).isNull();
    }

    @Test
    void filtersByStatus() {
        OutboxEntity sent = store("2026-12-03T10:00:00Z", true);
        OutboxEntity pending = store("2026-12-03T10:00:01Z", false);

        assertThat(records.findRecent(Optional.of(OutboxState.PENDING), 50))
                .extracting(OutboxRecordView::id).containsExactly(pending.getId());
        assertThat(records.findRecent(Optional.of(OutboxState.SENT), 50))
                .extracting(OutboxRecordView::id).containsExactly(sent.getId());
    }
}
