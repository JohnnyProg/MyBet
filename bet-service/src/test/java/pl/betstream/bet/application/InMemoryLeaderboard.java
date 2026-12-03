package pl.betstream.bet.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import pl.betstream.bet.application.port.out.Leaderboard;
import pl.betstream.bet.application.port.out.LeaderboardEntry;

/** Counts each bet once, like the Redis script; records every call and whether it ran inside a transaction. */
class InMemoryLeaderboard implements Leaderboard {

    record Call(UUID betId, UUID userId, BigDecimal payout, boolean afterCommit) {
    }

    private final InMemoryTransactions transactions;
    private final Set<UUID> counted = new HashSet<>();
    final Map<UUID, BigDecimal> scores = new HashMap<>();
    final List<Call> calls = new ArrayList<>();
    /** Thrown by recordWin (after recording the call, before counting) while set. */
    RuntimeException failure;

    InMemoryLeaderboard(InMemoryTransactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public void recordWin(UUID betId, UUID userId, BigDecimal payout) {
        calls.add(new Call(betId, userId, payout, !transactions.active()));
        if (failure != null) {
            throw failure;
        }
        if (counted.add(betId)) {
            scores.merge(userId, payout, BigDecimal::add);
        }
    }

    @Override
    public List<LeaderboardEntry> top(int limit) {
        List<Map.Entry<UUID, BigDecimal>> sorted = scores.entrySet().stream()
                .sorted(Map.Entry.<UUID, BigDecimal>comparingByValue().reversed()
                        .thenComparing(e -> e.getKey().toString(), Comparator.reverseOrder()))
                .limit(limit).toList();
        List<LeaderboardEntry> entries = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> entry : sorted) {
            entries.add(new LeaderboardEntry(entries.size() + 1, entry.getKey(), entry.getValue()));
        }
        return entries;
    }
}
