package pl.betstream.wallet.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.wallet.application.port.in.ReserveFunds;
import pl.betstream.wallet.application.port.out.FundsOutcomes;
import pl.betstream.wallet.application.port.out.FundsOutcomes.RejectionReason;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.ProcessedEvents;
import pl.betstream.wallet.application.port.out.Transactions;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.InsufficientFundsException;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.Wallet;

/**
 * Reserves stakes (design D6). In one transaction: record the event in {@code processed_events} and skip it
 * if it was processed before (Stage 6), skip a bet already reserved, otherwise reserve
 * the stake and append the {@code RESERVE} ledger entry, or record the rejection, and record the
 * outcome for bet-service.
 *
 * <p>Concurrent reservations of one wallet: the loser fails with
 * {@link ConcurrentWalletUpdateException} (or, for a concurrent duplicate, the ledger's unique
 * index), the whole transaction rolls back, and the caller retries against fresh state.
 */
public class ReserveFundsService implements ReserveFunds {

    private static final Logger log = LoggerFactory.getLogger(ReserveFundsService.class);

    private final Wallets wallets;
    private final Ledger ledger;
    private final FundsOutcomes outcomes;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;
    private final Clock clock;

    public ReserveFundsService(Wallets wallets, Ledger ledger, FundsOutcomes outcomes,
            ProcessedEvents processedEvents, Transactions transactions, Clock clock) {
        this.wallets = Objects.requireNonNull(wallets, "wallets must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.outcomes = Objects.requireNonNull(outcomes, "outcomes must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Outcome reserve(UUID eventId, UUID betId, UUID userId, BigDecimal stake) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(stake, "stake must not be null");
        Outcome outcome = transactions.inTransaction(() -> reserveInTransaction(eventId, betId, userId, stake));
        log.info("Bet {} of user {} with stake {}: {}", betId, userId, stake.toPlainString(), outcome);
        return outcome;
    }

    private Outcome reserveInTransaction(UUID eventId, UUID betId, UUID userId, BigDecimal stake) {
        if (!processedEvents.markProcessed(eventId)) {
            return Outcome.DUPLICATE_EVENT;
        }
        if (ledger.hasReservation(betId)) {
            return Outcome.ALREADY_RESERVED;
        }
        Optional<Wallet> wallet = wallets.find(userId);
        if (wallet.isEmpty()) {
            outcomes.rejected(betId, userId, stake, RejectionReason.WALLET_NOT_FOUND);
            return Outcome.REJECTED_WALLET_NOT_FOUND;
        }
        Wallet reserved;
        try {
            reserved = wallet.get().reserve(stake);
        } catch (InsufficientFundsException e) {
            outcomes.rejected(betId, userId, stake, RejectionReason.INSUFFICIENT_FUNDS);
            return Outcome.REJECTED_INSUFFICIENT_FUNDS;
        }
        wallets.save(reserved);
        ledger.append(LedgerEntry.reservation(UUID.randomUUID(), userId, betId, stake, clock.instant()));
        outcomes.reserved(betId, userId, stake);
        return Outcome.RESERVED;
    }
}
