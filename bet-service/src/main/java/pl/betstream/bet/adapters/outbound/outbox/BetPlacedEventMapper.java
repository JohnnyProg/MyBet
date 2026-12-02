package pl.betstream.bet.adapters.outbound.outbox;

import java.util.UUID;
import pl.betstream.bet.domain.Bet;
import pl.betstream.events.BetPlacedEvent;

/** Builds the {@code bet.placed} contract payload from a bet; the contract type stays in the adapters. */
public final class BetPlacedEventMapper {

    private BetPlacedEventMapper() {
    }

    /** The event announcing {@code bet}; it occurred when the bet was created. */
    public static BetPlacedEvent toEvent(Bet bet, UUID eventId) {
        return new BetPlacedEvent(eventId, bet.id(), bet.userId(), bet.matchId(), bet.selection().code(),
                bet.stake(), bet.odds(), bet.createdAt());
    }
}
