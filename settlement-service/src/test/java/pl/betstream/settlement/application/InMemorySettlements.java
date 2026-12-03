package pl.betstream.settlement.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import pl.betstream.settlement.application.port.out.Settlements;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Settlement;

/** {@link Settlements} in memory, enforcing the database's rules (one per bet, accepted bets only). */
class InMemorySettlements implements Settlements, InMemoryTransactions.Participant {

    private final InMemoryAcceptedBets acceptedBets;
    final Map<UUID, Settlement> settlements = new LinkedHashMap<>();

    InMemorySettlements(InMemoryTransactions transactions, InMemoryAcceptedBets acceptedBets) {
        this.acceptedBets = acceptedBets;
        transactions.register(this);
    }

    @Override
    public List<AcceptedBet> findUnsettled(UUID matchId) {
        return acceptedBets.bets.values().stream()
                .filter(bet -> bet.matchId().equals(matchId) && !settlements.containsKey(bet.betId()))
                .sorted(Comparator.comparing(AcceptedBet::acceptedAt).thenComparing(AcceptedBet::betId))
                .toList();
    }

    @Override
    public boolean isSettled(UUID betId) {
        return settlements.containsKey(betId);
    }

    @Override
    public void add(Settlement settlement) {
        if (!acceptedBets.bets.containsKey(settlement.betId())) {
            throw new IllegalStateException("bet " + settlement.betId() + " is not accepted");
        }
        if (settlements.putIfAbsent(settlement.betId(), settlement) != null) {
            throw new IllegalStateException("bet " + settlement.betId() + " is already settled");
        }
    }

    @Override
    public Object snapshot() {
        return new LinkedHashMap<>(settlements);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        settlements.clear();
        settlements.putAll((Map<UUID, Settlement>) snapshot);
    }
}
