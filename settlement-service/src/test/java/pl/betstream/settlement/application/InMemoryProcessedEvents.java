package pl.betstream.settlement.application;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import pl.betstream.settlement.application.port.out.ProcessedEvents;

/** Same semantics as the JDBC adapter; takes part in {@link InMemoryTransactions} rollbacks. */
class InMemoryProcessedEvents implements ProcessedEvents, InMemoryTransactions.Participant {

    private Set<UUID> ids = new HashSet<>();

    @Override
    public boolean markProcessed(UUID eventId) {
        return ids.add(eventId);
    }

    boolean contains(UUID eventId) {
        return ids.contains(eventId);
    }

    int size() {
        return ids.size();
    }

    @Override
    public Object snapshot() {
        return new HashSet<>(ids);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        ids = new HashSet<>((Set<UUID>) snapshot);
    }
}
