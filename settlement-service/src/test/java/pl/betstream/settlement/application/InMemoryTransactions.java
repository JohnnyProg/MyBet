package pl.betstream.settlement.application;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import pl.betstream.settlement.application.port.out.Transactions;

/**
 * Runs work directly; on an exception it restores the registered fakes to their state before the
 * transaction, like a database rollback. Nested calls join the outer transaction.
 */
class InMemoryTransactions implements Transactions {

    /** A fake whose state takes part in transactions. */
    interface Participant {
        Object snapshot();

        void restore(Object snapshot);
    }

    private final List<Participant> participants = new ArrayList<>();
    private boolean active;
    int committed;
    int rolledBack;

    void register(Participant... more) {
        participants.addAll(List.of(more));
    }

    boolean active() {
        return active;
    }

    @Override
    public <T> T inTransaction(Supplier<T> work) {
        if (active) {
            return work.get();
        }
        List<Object> snapshots = participants.stream().map(Participant::snapshot).toList();
        active = true;
        try {
            T result = work.get();
            committed++;
            return result;
        } catch (RuntimeException e) {
            for (int i = 0; i < participants.size(); i++) {
                participants.get(i).restore(snapshots.get(i));
            }
            rolledBack++;
            throw e;
        } finally {
            active = false;
        }
    }
}
