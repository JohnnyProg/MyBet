package pl.betstream.wallet.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.wallet.application.port.out.FundsOutcomes;

/** Records outcomes, and whether each was recorded inside a transaction. */
class InMemoryFundsOutcomes implements FundsOutcomes, InMemoryTransactions.Participant {

    record Outcome(UUID betId, UUID userId, BigDecimal amount, Optional<RejectionReason> rejection,
            boolean inTransaction) {
    }

    private final InMemoryTransactions transactions;
    private List<Outcome> outcomes = new ArrayList<>();
    /** Thrown by the next call instead of recording, then cleared. */
    RuntimeException failure;

    InMemoryFundsOutcomes(InMemoryTransactions transactions) {
        this.transactions = transactions;
    }

    @Override
    public void reserved(UUID betId, UUID userId, BigDecimal amount) {
        record(new Outcome(betId, userId, amount, Optional.empty(), transactions.active()));
    }

    @Override
    public void rejected(UUID betId, UUID userId, BigDecimal amount, RejectionReason reason) {
        record(new Outcome(betId, userId, amount, Optional.of(reason), transactions.active()));
    }

    private void record(Outcome outcome) {
        if (failure != null) {
            RuntimeException f = failure;
            failure = null;
            throw f;
        }
        outcomes.add(outcome);
    }

    List<Outcome> outcomes() {
        return List.copyOf(outcomes);
    }

    @Override
    public Object snapshot() {
        return new ArrayList<>(outcomes);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        outcomes = new ArrayList<>((List<Outcome>) snapshot);
    }
}
