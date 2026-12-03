package pl.betstream.bet.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.domain.Bet;

/** Notifies live clients without ever letting a notifier failure reach the caller. */
final class Notifications {

    private static final Logger log = LoggerFactory.getLogger(Notifications.class);

    private Notifications() {
    }

    static void send(BetStatusNotifier notifier, Bet bet) {
        try {
            notifier.statusChanged(bet);
        } catch (RuntimeException e) {
            log.warn("Could not notify live clients of bet {} ({}): {}", bet.id(), bet.status(), e.toString());
        }
    }
}
