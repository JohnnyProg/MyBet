package pl.betstream.settlement.application;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.settlement.application.port.out.Matches;

/** {@link Matches} in memory. Records which matches were locked; must be called inside a transaction. */
class InMemoryMatches implements Matches, InMemoryTransactions.Participant {

    private final InMemoryTransactions transactions;
    private final Map<UUID, Optional<String>> results = new HashMap<>();
    final Map<UUID, Integer> locks = new HashMap<>();

    InMemoryMatches(InMemoryTransactions transactions) {
        this.transactions = transactions;
        transactions.register(this);
    }

    @Override
    public Optional<String> lock(UUID matchId) {
        if (!transactions.active()) {
            throw new IllegalStateException("lock outside a transaction");
        }
        locks.merge(matchId, 1, Integer::sum);
        return results.computeIfAbsent(matchId, id -> Optional.empty());
    }

    @Override
    public void recordResult(UUID matchId, String result, Instant finishedAt) {
        if (!transactions.active() || results.getOrDefault(matchId, Optional.empty()).isPresent()) {
            throw new IllegalStateException("match " + matchId + " is not locked or already has a result");
        }
        results.put(matchId, Optional.of(result));
    }

    Optional<String> result(UUID matchId) {
        return results.getOrDefault(matchId, Optional.empty());
    }

    @Override
    public Object snapshot() {
        return new HashMap<>(results);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        results.clear();
        results.putAll((Map<UUID, Optional<String>>) snapshot);
    }
}
