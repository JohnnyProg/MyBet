package pl.betstream.settlement.adapters.outbound.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pl.betstream.settlement.adapters.outbound.persistence.OutboxStatus;
import pl.betstream.settlement.adapters.outbound.persistence.SpringDataOutboxRepository;

/**
 * Gauge {@code betstream.outbox.pending} (Prometheus {@code betstream_outbox_pending}): records of this
 * service's outbox not yet sent (Stage 7, service-metrics spec). The count is refreshed in the background
 * rather than on each scrape, so a slow or unreachable database never delays or fails a scrape; while it
 * cannot be read the gauge is {@code NaN}.
 */
@Component
public class OutboxPendingGauge {

    static final String NAME = "betstream.outbox.pending";

    private static final Logger log = LoggerFactory.getLogger(OutboxPendingGauge.class);

    private final SpringDataOutboxRepository outbox;
    private volatile double pending = Double.NaN;

    public OutboxPendingGauge(SpringDataOutboxRepository outbox, MeterRegistry registry) {
        this.outbox = outbox;
        Gauge.builder(NAME, this, OutboxPendingGauge::pending)
                .description("Outbox records not yet published to Kafka")
                .register(registry);
    }

    double pending() {
        return pending;
    }

    /** Counts pending records (served by the partial index {@code outbox_pending_idx}). */
    @Scheduled(fixedDelayString = "${betstream.metrics.outbox-pending-refresh:5s}")
    public void refresh() {
        try {
            pending = outbox.countByStatus(OutboxStatus.PENDING);
        } catch (RuntimeException e) {
            pending = Double.NaN;
            log.debug("Could not count pending outbox records: {}", e.toString());
        }
    }
}
