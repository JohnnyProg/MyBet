package pl.betstream.wallet.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.wallet.application.port.in.SettleFunds;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.ProcessedEvents;
import pl.betstream.wallet.application.port.out.Transactions;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.Wallet;

/**
 * Settles bets in wallets (Stage 5 design D6). In one transaction: record the event in
 * {@code processed_events} and skip it if it was processed before (Stage 6), skip a bet already settled,
 * otherwise take the stake from the bet's {@code RESERVE} entry, apply the win or loss to the
 * wallet and append the {@code PAYOUT} or {@code SETTLEMENT_LOSS} entry.
 *
 * <p>The stake comes from the wallet's own ledger, never from the event, so a wrong event cannot
 * release more than was reserved. A concurrent change of the same wallet fails with
 * {@link ConcurrentWalletUpdateException} (or, for a concurrent duplicate, the ledger's unique
 * index); the whole transaction rolls back and the caller retries against fresh state.
 */
public class SettleFundsService implements SettleFunds {

    private static final Logger log = LoggerFactory.getLogger(SettleFundsService.class);

    private final Wallets wallets;
    private final Ledger ledger;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;
    private final Clock clock;

    public SettleFundsService(Wallets wallets, Ledger ledger, ProcessedEvents processedEvents,
            Transactions transactions, Clock clock) {
        this.wallets = Objects.requireNonNull(wallets, "wallets must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Outcome settle(UUID eventId, UUID betId, UUID userId, BetResult result, BigDecimal payout) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(betId, "betId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(result, "result must not be null");
        Objects.requireNonNull(payout, "payout must not be null");
        Outcome outcome = transactions.inTransaction(() -> settleInTransaction(eventId, betId, userId, result, payout));
        log.info("Bet {} of user {} {} with payout {}: {}", betId, userId, result, payout.toPlainString(), outcome);
        return outcome;
    }

    private Outcome settleInTransaction(UUID eventId, UUID betId, UUID userId, BetResult result,
            BigDecimal payout) {
        if (!processedEvents.markProcessed(eventId)) {
            return Outcome.DUPLICATE_EVENT;
        }
        if (ledger.hasSettlement(betId)) {
            return Outcome.ALREADY_SETTLED;
        }
        LedgerEntry reservation = ledger.findReservation(betId)
                .filter(entry -> entry.userId().equals(userId))
                .orElseThrow(() -> new NoReservationException(betId, userId));
        Wallet wallet = wallets.find(userId).orElseThrow(() -> new NoReservationException(betId, userId));
        BigDecimal stake = reservation.amount();
        UUID entryId = UUID.randomUUID();
        return switch (result) {
            case WON -> {
                wallets.save(wallet.settleWin(stake, payout));
                ledger.append(LedgerEntry.payout(entryId, userId, betId, payout, clock.instant()));
                yield Outcome.PAID_OUT;
            }
            case LOST -> {
                wallets.save(wallet.settleLoss(stake));
                ledger.append(LedgerEntry.settlementLoss(entryId, userId, betId, stake, clock.instant()));
                yield Outcome.LOSS_RECORDED;
            }
        };
    }
}
