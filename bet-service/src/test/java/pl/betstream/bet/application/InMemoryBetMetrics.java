package pl.betstream.bet.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import pl.betstream.bet.application.port.out.BetMetrics;
import pl.betstream.bet.domain.RejectionReason;

/** Records every metric call. */
class InMemoryBetMetrics implements BetMetrics {

    record Decision(String outcome, RejectionReason reason, Duration sincePlacement) {
    }

    int placed;
    final List<Decision> decisions = new ArrayList<>();

    @Override
    public void betPlaced() {
        placed++;
    }

    @Override
    public void betAccepted(Duration sincePlacement) {
        decisions.add(new Decision("accepted", null, sincePlacement));
    }

    @Override
    public void betRejected(RejectionReason reason, Duration sincePlacement) {
        decisions.add(new Decision("rejected", reason, sincePlacement));
    }
}
