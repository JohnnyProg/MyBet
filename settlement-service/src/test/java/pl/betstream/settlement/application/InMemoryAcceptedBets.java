package pl.betstream.settlement.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.settlement.application.port.out.AcceptedBets;
import pl.betstream.settlement.domain.AcceptedBet;

/** {@link AcceptedBets} in memory, in insertion order. */
class InMemoryAcceptedBets implements AcceptedBets, InMemoryTransactions.Participant {

    final Map<UUID, AcceptedBet> bets = new LinkedHashMap<>();

    InMemoryAcceptedBets(InMemoryTransactions transactions) {
        transactions.register(this);
    }

    @Override
    public boolean addIfMissing(AcceptedBet bet) {
        return bets.putIfAbsent(bet.betId(), bet) == null;
    }

    @Override
    public Optional<AcceptedBet> find(UUID betId) {
        return Optional.ofNullable(bets.get(betId));
    }

    @Override
    public Object snapshot() {
        return new LinkedHashMap<>(bets);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        bets.clear();
        bets.putAll((Map<UUID, AcceptedBet>) snapshot);
    }
}
