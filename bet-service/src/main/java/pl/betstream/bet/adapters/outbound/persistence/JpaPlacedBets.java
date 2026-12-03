package pl.betstream.bet.adapters.outbound.persistence;

import jakarta.persistence.EntityExistsException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.bet.adapters.outbound.outbox.BetPlacedEventMapper;
import pl.betstream.bet.adapters.outbound.outbox.OutboxTraceContext;
import pl.betstream.bet.application.port.out.BetAlreadyExistsException;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.domain.Bet;
import pl.betstream.events.EventJson;
import pl.betstream.events.Topics;

/**
 * {@link PlacedBets} on {@code bets} and {@code outbox} of bet_db. {@link #add} writes the bet and
 * its {@code bet.placed} outbox record in one transaction, which makes "both or neither" structural.
 * The record keeps the trace context of the {@code POST /bets} request, so the relay continues that trace.
 */
@Repository
public class JpaPlacedBets implements PlacedBets {

    private static final String BETS_PRIMARY_KEY = "bets_pkey";

    @PersistenceContext
    private EntityManager entityManager;

    private final SpringDataBetRepository bets;
    private final SpringDataOutboxRepository outbox;
    private final OutboxTraceContext traceContext;

    public JpaPlacedBets(SpringDataBetRepository bets, SpringDataOutboxRepository outbox,
            OutboxTraceContext traceContext) {
        this.bets = bets;
        this.outbox = outbox;
        this.traceContext = traceContext;
    }

    @Override
    @Transactional
    public void add(Bet bet) {
        insertBet(bet);
        UUID eventId = UUID.randomUUID();
        String payload = EventJson.write(BetPlacedEventMapper.toEvent(bet, eventId));
        outbox.save(OutboxEntity.pending(eventId, bet.id(), Topics.BET_PLACED, bet.id().toString(), payload,
                bet.createdAt(), traceContext.capture()));
    }

    /**
     * {@code persist}, never {@code merge}: an existing id is a primary key violation, reported as
     * {@link BetAlreadyExistsException}, and never an update. Flushed at once so the violation
     * surfaces here, before the outbox record is written.
     */
    private void insertBet(Bet bet) {
        try {
            entityManager.persist(BetEntity.from(bet));
            entityManager.flush();
        } catch (EntityExistsException e) {
            throw new BetAlreadyExistsException(bet.id(), e);
        } catch (PersistenceException e) {
            if (e instanceof ConstraintViolationException violation
                    && BETS_PRIMARY_KEY.equals(violation.getConstraintName())) {
                throw new BetAlreadyExistsException(bet.id(), e);
            }
            throw e;
        }
    }

    /**
     * Updates the managed row (the one this transaction read with {@link #findById}, or a fresh
     * one); the {@code @Version} check of the flush fails if another transaction changed the bet in
     * between. Flushed at once so a conflict surfaces here, as Spring's
     * {@link ObjectOptimisticLockingFailureException}.
     */
    @Override
    @Transactional
    public void updateStatus(Bet bet) {
        BetEntity entity = entityManager.find(BetEntity.class, bet.id());
        if (entity == null) {
            throw new IllegalStateException("bet " + bet.id() + " does not exist");
        }
        entity.applyStatus(bet);
        try {
            entityManager.flush();
        } catch (OptimisticLockException e) {
            throw new ObjectOptimisticLockingFailureException(BetEntity.class, bet.id(), e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Bet> findById(UUID betId) {
        return bets.findById(betId).map(BetEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Bet> findByUser(UUID userId) {
        return bets.findByUserIdOrderByCreatedAtDescIdDesc(userId).stream().map(BetEntity::toDomain).toList();
    }
}
