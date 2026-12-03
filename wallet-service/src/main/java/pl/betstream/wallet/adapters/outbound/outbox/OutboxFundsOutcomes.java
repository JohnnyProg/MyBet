package pl.betstream.wallet.adapters.outbound.outbox;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;
import pl.betstream.wallet.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.wallet.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.wallet.application.port.out.FundsOutcomes;

/**
 * {@link FundsOutcomes} as {@code PENDING} outbox rows keyed by {@code betId}, published later by
 * the {@link OutboxRelay}. Must run inside the caller's transaction, so an outcome is stored
 * together with the balance change or not at all. The record keeps the current trace context (the
 * {@code bet.placed} listener's span), so the relay continues the bet's trace.
 */
@Component
public class OutboxFundsOutcomes implements FundsOutcomes {

    private final SpringDataOutboxRepository outbox;
    private final Clock clock;
    private final OutboxTraceContext traceContext;

    public OutboxFundsOutcomes(SpringDataOutboxRepository outbox, Clock clock, OutboxTraceContext traceContext) {
        this.outbox = outbox;
        this.clock = clock;
        this.traceContext = traceContext;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserved(UUID betId, UUID userId, BigDecimal amount) {
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        store(eventId, betId, Topics.WALLET_FUNDS_RESERVED,
                EventJson.write(FundsEventMapper.reserved(eventId, betId, userId, amount, now)), now);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void rejected(UUID betId, UUID userId, BigDecimal amount, RejectionReason reason) {
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        store(eventId, betId, Topics.WALLET_FUNDS_REJECTED,
                EventJson.write(FundsEventMapper.rejected(eventId, betId, userId, amount, reason, now)), now);
    }

    private void store(UUID eventId, UUID betId, String topic, String payload, Instant now) {
        outbox.save(OutboxEntity.pending(eventId, betId, topic, betId.toString(), payload, now,
                traceContext.capture()));
    }
}
