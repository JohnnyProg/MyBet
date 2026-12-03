package pl.betstream.bet.application;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.application.port.out.BetAlreadyExistsException;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.domain.Bet;

/** Keyed by bet id like the {@code bets} primary key; {@link #failure} simulates a failing transaction. */
class InMemoryPlacedBets implements PlacedBets, InMemoryTransactions.Participant {

    private Map<UUID, Bet> bets = new LinkedHashMap<>();
    RuntimeException failure;
    int adds;
    int updates;

    @Override
    public synchronized void add(Bet bet) {
        adds++;
        if (failure != null) {
            throw failure;
        }
        if (bets.containsKey(bet.id())) {
            throw new BetAlreadyExistsException(bet.id(), null);
        }
        bets.put(bet.id(), bet);
    }

    @Override
    public synchronized void updateStatus(Bet bet) {
        if (failure != null) {
            throw failure;
        }
        if (!bets.containsKey(bet.id())) {
            throw new IllegalStateException("bet " + bet.id() + " does not exist");
        }
        bets.put(bet.id(), bet);
        updates++;
    }

    /** Puts a bet as stored, e.g. as test setup. */
    synchronized void put(Bet bet) {
        bets.put(bet.id(), bet);
    }

    @Override
    public synchronized Optional<Bet> findById(UUID betId) {
        return Optional.ofNullable(bets.get(betId));
    }

    @Override
    public synchronized List<Bet> findByUser(UUID userId) {
        return bets.values().stream()
                .filter(bet -> bet.userId().equals(userId))
                .sorted(Comparator.comparing(Bet::createdAt).thenComparing(Bet::id).reversed())
                .toList();
    }

    synchronized int count() {
        return bets.size();
    }

    @Override
    public synchronized Object snapshot() {
        return new LinkedHashMap<>(bets);
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized void restore(Object snapshot) {
        bets = new LinkedHashMap<>((Map<UUID, Bet>) snapshot);
    }
}
