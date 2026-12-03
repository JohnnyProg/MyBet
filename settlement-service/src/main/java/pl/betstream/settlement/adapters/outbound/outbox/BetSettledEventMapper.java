package pl.betstream.settlement.adapters.outbound.outbox;

import java.time.Instant;
import java.util.UUID;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.settlement.domain.Outcome;
import pl.betstream.settlement.domain.Settlement;

/** Builds the {@code bet.settled} contract payload; the contract types stay in the adapters. */
public final class BetSettledEventMapper {

    private BetSettledEventMapper() {
    }

    public static BetSettledEvent settled(UUID eventId, Settlement settlement, Instant occurredAt) {
        return new BetSettledEvent(eventId, settlement.betId(), settlement.userId(), settlement.matchId(),
                outcome(settlement.outcome()), settlement.payout(), occurredAt);
    }

    static BetOutcome outcome(Outcome outcome) {
        return switch (outcome) {
            case WON -> BetOutcome.WON;
            case LOST -> BetOutcome.LOST;
        };
    }
}
