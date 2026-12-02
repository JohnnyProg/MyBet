package pl.betstream.bet.adapters.outbound.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Outbox records; public so the relay and tests can use it. */
public interface SpringDataOutboxRepository extends JpaRepository<OutboxEntity, UUID> {
}
