package pl.betstream.settlement.application;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.settlement.application.port.in.SettleMatch;
import pl.betstream.settlement.application.port.out.Matches;
import pl.betstream.settlement.application.port.out.ProcessedEvents;
import pl.betstream.settlement.application.port.out.SettlementAnnouncements;
import pl.betstream.settlement.application.port.out.Settlements;
import pl.betstream.settlement.application.port.out.Transactions;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Selections;

/**
 * Settles a finished match (design D5). In one transaction: record the event in
 * {@code processed_events} (Stage 6; an already processed event changes nothing), then, holding the
 * match's lock, store the
 * result, then settle every accepted, unsettled bet of the match. The lock keeps a concurrent
 * {@link RecordAcceptedBetService} from slipping a bet in between; the "unsettled" filter makes a
 * repeated {@code FINISHED} event a no-op.
 */
public class SettleMatchService implements SettleMatch {

    private static final Logger log = LoggerFactory.getLogger(SettleMatchService.class);

    private final Matches matches;
    private final Settlements settlements;
    private final SettlementWriter writer;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;
    private final Clock clock;

    public SettleMatchService(Matches matches, Settlements settlements, SettlementAnnouncements announcements,
            ProcessedEvents processedEvents, Transactions transactions, Clock clock) {
        this.matches = Objects.requireNonNull(matches, "matches must not be null");
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.writer = new SettlementWriter(settlements, announcements, clock);
    }

    @Override
    public Result finished(UUID eventId, UUID matchId, String result) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(matchId, "matchId must not be null");
        Selections.require("result", result);
        Result outcome = transactions.inTransaction(() -> processedEvents.markProcessed(eventId)
                ? settleInTransaction(matchId, result)
                : Result.duplicate());
        if (outcome.duplicateEvent()) {
            log.info("Ignoring FINISHED event {} of match {}: already processed", eventId, matchId);
        } else if (outcome.conflictingResult()) {
            log.error("Ignoring result {} of match {}: it already finished with another result", result, matchId);
        } else {
            log.info("Match {} finished with {}: {} bet(s) settled", matchId, result, outcome.settled());
        }
        return outcome;
    }

    private Result settleInTransaction(UUID matchId, String result) {
        Optional<String> stored = matches.lock(matchId);
        if (stored.isPresent() && !stored.get().equals(result)) {
            return new Result(0, true);
        }
        if (stored.isEmpty()) {
            matches.recordResult(matchId, result, clock.instant());
        }
        List<AcceptedBet> unsettled = settlements.findUnsettled(matchId);
        unsettled.forEach(bet -> writer.settle(bet, result));
        return new Result(unsettled.size(), false);
    }
}
