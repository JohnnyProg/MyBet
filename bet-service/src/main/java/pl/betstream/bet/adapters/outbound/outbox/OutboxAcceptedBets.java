package pl.betstream.bet.adapters.outbound.outbox;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.bet.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.bet.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.bet.application.port.out.AcceptedBets;
import pl.betstream.bet.domain.Bet;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;

/**
 * {@link AcceptedBets} as {@code PENDING} outbox rows on {@code bet.accepted}, keyed by
 * {@code matchId} so all accepted bets of a match reach settlement in order; published by the
 * existing {@link OutboxRelay}. Must run inside the caller's transaction.
 */
@Component
public class OutboxAcceptedBets implements AcceptedBets {

    private final SpringDataOutboxRepository outbox;
    private final Clock clock;

    public OutboxAcceptedBets(SpringDataOutboxRepository outbox, Clock clock) {
        this.outbox = outbox;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Bet bet) {
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        String payload = EventJson.write(BetAcceptedEventMapper.toEvent(bet, eventId, now));
        outbox.save(OutboxEntity.pending(eventId, bet.id(), Topics.BET_ACCEPTED, bet.matchId().toString(), payload,
                now));
    }
}
