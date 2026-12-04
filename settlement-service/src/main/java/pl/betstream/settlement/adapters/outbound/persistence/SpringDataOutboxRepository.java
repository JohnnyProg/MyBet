package pl.betstream.settlement.adapters.outbound.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Outbox records; public so the relay and tests can use it. */
public interface SpringDataOutboxRepository extends JpaRepository<OutboxEntity, UUID> {

    /**
     * The oldest pending records, locked until the surrounding transaction ends. Rows another
     * transaction has locked are skipped, so concurrent relays never take the same record. Must be
     * called inside a transaction.
     */
    @Query(value = """
            SELECT * FROM outbox
            WHERE status = 'PENDING'
            ORDER BY created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<OutboxEntity> lockPending(@Param("limit") int limit);

    /** Number of records in {@code status} (metrics only; takes no locks). */
    long countByStatus(OutboxStatus status);
}
