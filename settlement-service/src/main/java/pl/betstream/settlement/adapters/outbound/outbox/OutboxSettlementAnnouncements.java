package pl.betstream.settlement.adapters.outbound.outbox;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;
import pl.betstream.settlement.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.settlement.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.settlement.application.port.out.SettlementAnnouncements;
import pl.betstream.settlement.domain.Settlement;

/**
 * {@link SettlementAnnouncements} as {@code PENDING} outbox rows on {@code bet.settled}, keyed by
 * {@code betId}, published later by the outbox relay. Must run inside the caller's transaction, so
 * an announcement is stored together with its settlement or not at all. The record keeps the current
 * trace context (the {@code match.events} listener's span), so the relay continues that trace.
 */
@Component
public class OutboxSettlementAnnouncements implements SettlementAnnouncements {

    private final SpringDataOutboxRepository outbox;
    private final Clock clock;
    private final OutboxTraceContext traceContext;

    public OutboxSettlementAnnouncements(SpringDataOutboxRepository outbox, Clock clock,
            OutboxTraceContext traceContext) {
        this.outbox = outbox;
        this.clock = clock;
        this.traceContext = traceContext;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void announce(Settlement settlement) {
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        String payload = EventJson.write(BetSettledEventMapper.settled(eventId, settlement, now));
        UUID betId = settlement.betId();
        outbox.save(OutboxEntity.pending(eventId, betId, Topics.BET_SETTLED, betId.toString(), payload, now,
                traceContext.capture()));
    }
}
