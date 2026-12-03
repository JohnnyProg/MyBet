package pl.betstream.settlement.application;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.settlement.application.port.in.RecordAcceptedBet;
import pl.betstream.settlement.application.port.out.AcceptedBets;
import java.util.UUID;
import pl.betstream.settlement.application.port.out.Matches;
import pl.betstream.settlement.application.port.out.ProcessedEvents;
import pl.betstream.settlement.application.port.out.SettlementAnnouncements;
import pl.betstream.settlement.application.port.out.Settlements;
import pl.betstream.settlement.application.port.out.Transactions;
import pl.betstream.settlement.domain.AcceptedBet;

/**
 * Records accepted bets (design D5). In one transaction: record the event in {@code processed_events}
 * (Stage 6; an already processed event changes nothing), then, holding the match's lock, store the bet
 * unless stored, and if the match already finished and the bet is unsettled, settle it at once,
 * using the stored copy of the bet.
 */
public class RecordAcceptedBetService implements RecordAcceptedBet {

    private static final Logger log = LoggerFactory.getLogger(RecordAcceptedBetService.class);

    private final Matches matches;
    private final AcceptedBets acceptedBets;
    private final Settlements settlements;
    private final SettlementWriter writer;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;

    public RecordAcceptedBetService(Matches matches, AcceptedBets acceptedBets, Settlements settlements,
            SettlementAnnouncements announcements, ProcessedEvents processedEvents, Transactions transactions,
            Clock clock) {
        this.matches = Objects.requireNonNull(matches, "matches must not be null");
        this.acceptedBets = Objects.requireNonNull(acceptedBets, "acceptedBets must not be null");
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.writer = new SettlementWriter(settlements, announcements, clock);
    }

    @Override
    public Outcome accepted(UUID eventId, AcceptedBet bet) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(bet, "bet must not be null");
        Outcome outcome = transactions.inTransaction(() -> processedEvents.markProcessed(eventId)
                ? recordInTransaction(bet)
                : Outcome.DUPLICATE_EVENT);
        log.info("Accepted bet {} of match {}: {}", bet.betId(), bet.matchId(), outcome);
        return outcome;
    }

    private Outcome recordInTransaction(AcceptedBet bet) {
        Optional<String> result = matches.lock(bet.matchId());
        boolean added = acceptedBets.addIfMissing(bet);
        if (result.isPresent() && !settlements.isSettled(bet.betId())) {
            AcceptedBet stored = acceptedBets.find(bet.betId()).orElseThrow();
            writer.settle(stored, result.get());
            return Outcome.RECORDED_AND_SETTLED;
        }
        return added ? Outcome.RECORDED : Outcome.ALREADY_RECORDED;
    }
}
