package pl.betstream.bet.adapters.outbound.outbox;

import java.time.Instant;
import java.util.UUID;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.events.BetAcceptedEvent;

/** Builds the {@code bet.accepted} contract payload from an accepted bet; the contract type stays in the adapters. */
public final class BetAcceptedEventMapper {

    private BetAcceptedEventMapper() {
    }

    /** The event announcing that {@code bet} was accepted at {@code occurredAt}. */
    public static BetAcceptedEvent toEvent(Bet bet, UUID eventId, Instant occurredAt) {
        if (bet.status() != BetStatus.ACCEPTED) {
            throw new IllegalArgumentException("bet " + bet.id() + " is " + bet.status() + ", not ACCEPTED");
        }
        return new BetAcceptedEvent(eventId, bet.id(), bet.userId(), bet.matchId(), bet.selection().code(),
                bet.stake(), bet.odds(), occurredAt);
    }
}
