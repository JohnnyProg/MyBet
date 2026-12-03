package pl.betstream.settlement.application;

import java.util.ArrayList;
import java.util.List;
import pl.betstream.settlement.application.port.out.SettlementAnnouncements;
import pl.betstream.settlement.domain.Settlement;

/** {@link SettlementAnnouncements} in memory; can be told to fail, like a broken outbox write. */
class InMemorySettlementAnnouncements implements SettlementAnnouncements, InMemoryTransactions.Participant {

    final List<Settlement> announced = new ArrayList<>();
    boolean failing;

    InMemorySettlementAnnouncements(InMemoryTransactions transactions) {
        transactions.register(this);
    }

    @Override
    public void announce(Settlement settlement) {
        if (failing) {
            throw new IllegalStateException("outbox unavailable");
        }
        announced.add(settlement);
    }

    @Override
    public Object snapshot() {
        return new ArrayList<>(announced);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        announced.clear();
        announced.addAll((List<Settlement>) snapshot);
    }
}
