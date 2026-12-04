package pl.betstream.bet.application.port.out;

import java.time.Duration;
import pl.betstream.bet.domain.RejectionReason;

/**
 * Business metrics of bet placement and the acceptance saga (Stage 7, service-metrics spec). Called by
 * the application services only for actual changes: a new bet, a bet that really changed to
 * {@code ACCEPTED} or {@code REJECTED} — never for idempotent replays or redelivered events.
 * Implementations must not throw.
 */
public interface BetMetrics {

    /** A new bet was stored. */
    void betPlaced();

    /** A bet changed to {@code ACCEPTED}, {@code sincePlacement} after it was placed. */
    void betAccepted(Duration sincePlacement);

    /** A bet changed to {@code REJECTED} for {@code reason}, {@code sincePlacement} after it was placed. */
    void betRejected(RejectionReason reason, Duration sincePlacement);
}
