package pl.betstream.bet.application;

import java.util.ArrayList;
import java.util.List;
import pl.betstream.bet.application.port.out.AcceptedBets;
import pl.betstream.bet.domain.Bet;

/** Records announcements, and whether each was recorded inside a transaction. */
class InMemoryAcceptedBets implements AcceptedBets, InMemoryTransactions.Participant {

    record Recorded(Bet bet, boolean inTransaction) {
    }

    private final InMemoryTransactions transactions;
    private List<Recorded> recorded = new ArrayList<>();
    /** Thrown by the next call instead of recording, then cleared. */
    RuntimeException failure;

    InMemoryAcceptedBets(InMemoryTransactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public void record(Bet bet) {
        if (failure != null) {
            RuntimeException f = failure;
            failure = null;
            throw f;
        }
        recorded.add(new Recorded(bet, transactions.active()));
    }

    List<Recorded> recorded() {
        return List.copyOf(recorded);
    }

    @Override
    public Object snapshot() {
        return new ArrayList<>(recorded);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        recorded = new ArrayList<>((List<Recorded>) snapshot);
    }
}
