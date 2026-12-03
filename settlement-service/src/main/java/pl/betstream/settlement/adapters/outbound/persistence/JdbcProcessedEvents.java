package pl.betstream.settlement.adapters.outbound.persistence;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.settlement.application.port.out.ProcessedEvents;

/**
 * {@link ProcessedEvents} on {@code processed_events} of settlement_db. {@code ON CONFLICT DO NOTHING} turns a
 * repeat into "0 rows", never an error, so the caller's transaction stays usable; a concurrent insert of the
 * same id blocks on the primary key until the other transaction ends. {@code MANDATORY}: recording outside
 * the business transaction would break atomicity, so it fails instead.
 */
@Repository
public class JdbcProcessedEvents implements ProcessedEvents {

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public JdbcProcessedEvents(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId) {
        return jdbc.update("INSERT INTO processed_events (event_id, processed_at) VALUES (?, ?) "
                + "ON CONFLICT (event_id) DO NOTHING", eventId, Timestamp.from(clock.instant())) == 1;
    }
}
