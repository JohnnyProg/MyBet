package pl.betstream.bet.adapters.outbound.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.RejectionReason;

class MicrometerBetMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MicrometerBetMetrics metrics = new MicrometerBetMetrics(registry);

    @Test
    void allMetersExistAtZeroFromTheStart() {
        assertThat(registry.get(MicrometerBetMetrics.PLACED).counter().count()).isZero();
        assertThat(registry.get(MicrometerBetMetrics.ACCEPTED).counter().count()).isZero();
        for (RejectionReason reason : RejectionReason.values()) {
            assertThat(registry.get(MicrometerBetMetrics.REJECTED).tag("reason", reason.name()).counter().count())
                    .isZero();
        }
        assertThat(registry.get(MicrometerBetMetrics.DECISION).tag("outcome", "accepted").timer().count()).isZero();
        assertThat(registry.get(MicrometerBetMetrics.DECISION).tag("outcome", "rejected").timer().count()).isZero();
    }

    @Test
    void countsPlacedBets() {
        metrics.betPlaced();
        metrics.betPlaced();

        assertThat(registry.get(MicrometerBetMetrics.PLACED).counter().count()).isEqualTo(2);
    }

    @Test
    void countsAndTimesAcceptedBets() {
        metrics.betAccepted(Duration.ofMillis(800));

        assertThat(registry.get(MicrometerBetMetrics.ACCEPTED).counter().count()).isEqualTo(1);
        assertThat(registry.get(MicrometerBetMetrics.DECISION).tag("outcome", "accepted").timer()
                .totalTime(TimeUnit.MILLISECONDS)).isEqualTo(800);
    }

    @Test
    void countsRejectedBetsPerReasonAndTimesThem() {
        metrics.betRejected(RejectionReason.INSUFFICIENT_FUNDS, Duration.ofSeconds(2));

        assertThat(registry.get(MicrometerBetMetrics.REJECTED).tag("reason", "INSUFFICIENT_FUNDS").counter().count())
                .isEqualTo(1);
        assertThat(registry.get(MicrometerBetMetrics.REJECTED).tag("reason", "WALLET_NOT_FOUND").counter().count())
                .isZero();
        assertThat(registry.get(MicrometerBetMetrics.DECISION).tag("outcome", "rejected").timer().count()).isEqualTo(1);
    }
}
