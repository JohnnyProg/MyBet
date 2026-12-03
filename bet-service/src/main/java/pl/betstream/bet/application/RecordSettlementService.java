package pl.betstream.bet.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.RecordSettlement;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.application.port.out.Leaderboard;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.application.port.out.ProcessedEvents;
import pl.betstream.bet.application.port.out.Transactions;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetAlreadyDecidedException;
import pl.betstream.bet.domain.BetOutcome;
import pl.betstream.bet.domain.BetStatus;

/**
 * Applies settlements (Stage 5 design D8):
 * <ol>
 *   <li>In one transaction: record the event in {@code processed_events} (Stage 6), load the bet,
 *       settle it, and store it on an actual change. An already processed event changes nothing.</li>
 *   <li>After the commit, on a change, notify live clients.</li>
 *   <li>Then, for a won bet, whether it changed now or was a repeat (also an already processed
 *       event), count the payout on the
 *       leaderboard. The leaderboard counts each bet once, so calling it on repeats is safe and
 *       heals a previous delivery whose leaderboard update failed after the commit.</li>
 * </ol>
 * A contradiction, or a settlement of a bet that is not accepted, is logged and changes nothing.
 * The leaderboard is credited to the user stored with the bet.
 */
public class RecordSettlementService implements RecordSettlement {

    private static final Logger log = LoggerFactory.getLogger(RecordSettlementService.class);

    private record Applied(Bet bet, boolean changed) {
    }

    private final PlacedBets bets;
    private final BetStatusNotifier notifier;
    private final Leaderboard leaderboard;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;

    public RecordSettlementService(PlacedBets bets, BetStatusNotifier notifier, Leaderboard leaderboard,
            ProcessedEvents processedEvents, Transactions transactions) {
        this.bets = Objects.requireNonNull(bets, "bets must not be null");
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
        this.leaderboard = Objects.requireNonNull(leaderboard, "leaderboard must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    @Override
    public void settled(UUID eventId, UUID betId, BetOutcome outcome, BigDecimal payout) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Optional<Applied> applied = transactions.inTransaction(() -> {
            if (!processedEvents.markProcessed(eventId)) {
                log.info("Ignoring settlement event {} for bet {}: already processed", eventId, betId);
                // Still let a win reach the leaderboard: its update after the first commit may have failed.
                return bets.findById(betId).map(bet -> new Applied(bet, false));
            }
            Bet bet = bets.findById(betId).orElseThrow(() -> new UnknownBetException(betId));
            Bet next;
            try {
                next = bet.settle(outcome, payout);
            } catch (BetAlreadyDecidedException e) {
                log.warn("Ignoring settlement of bet {}: it is {}, so it cannot become {}",
                        betId, e.current(), e.requested());
                return Optional.<Applied>empty();
            }
            if (next == bet) {
                log.info("Ignoring repeated settlement of bet {}: already {}", betId, bet.status());
                return Optional.of(new Applied(bet, false));
            }
            bets.updateStatus(next);
            return Optional.of(new Applied(next, true));
        });
        if (applied.isEmpty()) {
            return;
        }
        Bet bet = applied.get().bet();
        if (applied.get().changed()) {
            log.info("Bet {} is {} with payout {}", bet.id(), bet.status(), bet.payout().orElseThrow());
            Notifications.send(notifier, bet);
        }
        if (bet.status() == BetStatus.WON) {
            leaderboard.recordWin(bet.id(), bet.userId(), bet.payout().orElseThrow());
        }
    }
}
