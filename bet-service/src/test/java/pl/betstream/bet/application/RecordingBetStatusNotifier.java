package pl.betstream.bet.application;

import java.util.ArrayList;
import java.util.List;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.domain.Bet;

/** Records notifications, and whether each was sent outside a transaction (i.e. after the commit). */
class RecordingBetStatusNotifier implements BetStatusNotifier {

    record Notification(Bet bet, boolean afterCommit) {
    }

    private final InMemoryTransactions transactions;
    private final List<Notification> notifications = new ArrayList<>();
    /** Thrown by every call after recording it. */
    RuntimeException failure;

    RecordingBetStatusNotifier(InMemoryTransactions transactions) {
        this.transactions = transactions;
    }

    RecordingBetStatusNotifier() {
        this(new InMemoryTransactions());
    }

    @Override
    public synchronized void statusChanged(Bet bet) {
        notifications.add(new Notification(bet, !transactions.active()));
        if (failure != null) {
            throw failure;
        }
    }

    synchronized List<Notification> notifications() {
        return List.copyOf(notifications);
    }

    synchronized List<Bet> bets() {
        return notifications.stream().map(Notification::bet).toList();
    }
}
