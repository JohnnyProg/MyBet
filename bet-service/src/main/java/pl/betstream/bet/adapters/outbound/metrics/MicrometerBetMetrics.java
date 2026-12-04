package pl.betstream.bet.adapters.outbound.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.port.out.BetMetrics;
import pl.betstream.bet.domain.RejectionReason;

/**
 * {@link BetMetrics} as Micrometer meters (Stage 7 design D5). In Prometheus:
 * {@code betstream_bets_placed_total}, {@code betstream_bets_accepted_total},
 * {@code betstream_bets_rejected_total{reason}} and the histogram {@code betstream_bets_decision_seconds{outcome}}.
 * All meters are registered at startup, so dashboards show 0 rather than "no data" before the first bet.
 */
@Component
public class MicrometerBetMetrics implements BetMetrics {

    static final String PLACED = "betstream.bets.placed";
    static final String ACCEPTED = "betstream.bets.accepted";
    static final String REJECTED = "betstream.bets.rejected";
    static final String DECISION = "betstream.bets.decision";

    private final Counter placed;
    private final Counter accepted;
    private final Map<RejectionReason, Counter> rejected = new EnumMap<>(RejectionReason.class);
    private final Timer acceptedLatency;
    private final Timer rejectedLatency;

    public MicrometerBetMetrics(MeterRegistry registry) {
        this.placed = Counter.builder(PLACED).description("Newly placed bets (POST /bets answered 202)")
                .register(registry);
        this.accepted = Counter.builder(ACCEPTED).description("Bets changed to ACCEPTED").register(registry);
        for (RejectionReason reason : RejectionReason.values()) {
            rejected.put(reason, Counter.builder(REJECTED).description("Bets changed to REJECTED")
                    .tag("reason", reason.name()).register(registry));
        }
        this.acceptedLatency = decisionTimer(registry, "accepted");
        this.rejectedLatency = decisionTimer(registry, "rejected");
    }

    private static Timer decisionTimer(MeterRegistry registry, String outcome) {
        return Timer.builder(DECISION).description("Time from placing a bet to the wallet's decision")
                .tag("outcome", outcome)
                .publishPercentileHistogram()
                .register(registry);
    }

    @Override
    public void betPlaced() {
        placed.increment();
    }

    @Override
    public void betAccepted(Duration sincePlacement) {
        accepted.increment();
        acceptedLatency.record(sincePlacement);
    }

    @Override
    public void betRejected(RejectionReason reason, Duration sincePlacement) {
        rejected.get(reason).increment();
        rejectedLatency.record(sincePlacement);
    }
}
