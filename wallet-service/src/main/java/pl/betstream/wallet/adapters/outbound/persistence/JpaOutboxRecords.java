package pl.betstream.wallet.adapters.outbound.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.wallet.application.port.out.OutboxRecordView;
import pl.betstream.wallet.application.port.out.OutboxRecords;
import pl.betstream.wallet.application.port.out.OutboxState;

/**
 * {@link OutboxRecords} on wallet_db's {@code outbox}. Plain {@code SELECT}s in a read-only transaction:
 * under MVCC they neither block nor are blocked by the relay's {@code FOR UPDATE SKIP LOCKED}.
 */
@Repository
public class JpaOutboxRecords implements OutboxRecords {

    private final SpringDataOutboxRepository outbox;

    public JpaOutboxRecords(SpringDataOutboxRepository outbox) {
        this.outbox = outbox;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OutboxRecordView> findRecent(Optional<OutboxState> status, int limit) {
        PageRequest page = PageRequest.of(0, limit);
        List<OutboxEntity> rows = status
                .map(s -> outbox.findByStatusOrderByCreatedAtDescIdDesc(OutboxStatus.valueOf(s.name()), page))
                .orElseGet(() -> outbox.findAllByOrderByCreatedAtDescIdDesc(page));
        return rows.stream().map(JpaOutboxRecords::toView).toList();
    }

    private static OutboxRecordView toView(OutboxEntity row) {
        return new OutboxRecordView(row.getId(), row.aggregateId(), row.topic(), row.messageKey(),
                OutboxState.valueOf(row.status().name()), row.createdAt(), row.sentAt(), row.payload());
    }
}
