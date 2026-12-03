package pl.betstream.settlement.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import pl.betstream.settlement.domain.AcceptedBet;

/** The in-memory fakes and both use cases wired together, sharing one transaction fake. */
class SettlementFixture {

    static final Instant ACCEPTED = Instant.parse("2026-12-03T12:00:00Z");
    static final Instant NOW = Instant.parse("2026-12-03T14:00:00Z");

    final InMemoryTransactions transactions = new InMemoryTransactions();
    final InMemoryMatches matches = new InMemoryMatches(transactions);
    final InMemoryAcceptedBets acceptedBets = new InMemoryAcceptedBets(transactions);
    final InMemorySettlements settlements = new InMemorySettlements(transactions, acceptedBets);
    final InMemorySettlementAnnouncements announcements = new InMemorySettlementAnnouncements(transactions);
    final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();

    {
        transactions.register(processedEvents);
    }

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final SettleMatchService settleMatch =
            new SettleMatchService(matches, settlements, announcements, processedEvents, transactions, clock);
    final RecordAcceptedBetService recordAcceptedBet =
            new RecordAcceptedBetService(matches, acceptedBets, settlements, announcements, processedEvents,
                    transactions, clock);

    static AcceptedBet bet(UUID matchId, String selection, String stake, String odds) {
        return new AcceptedBet(UUID.randomUUID(), UUID.randomUUID(), matchId, selection, new BigDecimal(stake),
                new BigDecimal(odds), ACCEPTED);
    }
}
