package pl.betstream.bet.application;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.RecordFundsOutcome;
import pl.betstream.bet.application.port.out.AcceptedBets;
import pl.betstream.bet.application.port.out.BetMetrics;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.application.port.out.ProcessedEvents;
import pl.betstream.bet.application.port.out.Transactions;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetAlreadyDecidedException;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.RejectionReason;

/**
 * Applies wallet outcomes (design D10). In one transaction: record the event in
 * {@code processed_events} (Stage 6; an already processed event changes nothing), load the bet, apply
 * the decision, and
 * for an actual change store the new status and, when accepted, the {@code bet.accepted} record.
 * After the commit, live clients are notified of the change and it is counted ({@link BetMetrics}, timed
 * from the bet's placement). Repeats (same decision) and
 * contradictions (the opposite decision on a decided bet) change nothing and notify no one.
 */
public class RecordFundsOutcomeService implements RecordFundsOutcome {

    private static final Logger log = LoggerFactory.getLogger(RecordFundsOutcomeService.class);

    private final PlacedBets bets;
    private final AcceptedBets acceptedBets;
    private final BetStatusNotifier notifier;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;
    private final BetMetrics metrics;
    private final Clock clock;

    public RecordFundsOutcomeService(PlacedBets bets, AcceptedBets acceptedBets, BetStatusNotifier notifier,
            ProcessedEvents processedEvents, Transactions transactions, BetMetrics metrics, Clock clock) {
        this.bets = Objects.requireNonNull(bets, "bets must not be null");
        this.acceptedBets = Objects.requireNonNull(acceptedBets, "acceptedBets must not be null");
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void fundsReserved(UUID eventId, UUID betId) {
        decide(eventId, betId, Bet::accept);
    }

    @Override
    public void fundsRejected(UUID eventId, UUID betId, RejectionReason reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        decide(eventId, betId, bet -> bet.reject(reason));
    }

    private void decide(UUID eventId, UUID betId, UnaryOperator<Bet> decision) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Optional<Bet> changed = transactions.inTransaction(() -> {
            if (!processedEvents.markProcessed(eventId)) {
                log.info("Ignoring wallet outcome event {} for bet {}: already processed", eventId, betId);
                return Optional.<Bet>empty();
            }
            Bet bet = bets.findById(betId).orElseThrow(() -> new UnknownBetException(betId));
            Bet next;
            try {
                next = decision.apply(bet);
            } catch (BetAlreadyDecidedException e) {
                log.warn("Ignoring contradicting wallet outcome for bet {}: it is already {}, not {}",
                        betId, e.current(), e.requested());
                return Optional.<Bet>empty();
            }
            if (next == bet) {
                log.info("Ignoring repeated wallet outcome for bet {}: already {}", betId, bet.status());
                return Optional.<Bet>empty();
            }
            bets.updateStatus(next);
            if (next.status() == BetStatus.ACCEPTED) {
                acceptedBets.record(next);
            }
            return Optional.of(next);
        });
        changed.ifPresent(bet -> {
            log.info("Bet {} is {}{}", bet.id(), bet.status(),
                    bet.rejectionReason().map(reason -> " (" + reason + ")").orElse(""));
            count(bet);
            Notifications.send(notifier, bet);
        });
    }

    /** Counts an actual decision, timed from the bet's placement (never negative). */
    private void count(Bet decided) {
        Duration sincePlacement = Duration.between(decided.createdAt(), clock.instant());
        if (sincePlacement.isNegative()) {
            sincePlacement = Duration.ZERO;
        }
        if (decided.status() == BetStatus.ACCEPTED) {
            metrics.betAccepted(sincePlacement);
        } else if (decided.status() == BetStatus.REJECTED) {
            metrics.betRejected(decided.rejectionReason().orElseThrow(), sincePlacement);
        }
    }
}
