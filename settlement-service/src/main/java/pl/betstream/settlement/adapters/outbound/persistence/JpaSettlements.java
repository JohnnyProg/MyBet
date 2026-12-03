package pl.betstream.settlement.adapters.outbound.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.settlement.application.port.out.Settlements;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Settlement;

/** {@link Settlements} on {@code settlements} of settlement_db. */
@Repository
public class JpaSettlements implements Settlements {

    @PersistenceContext
    private EntityManager entityManager;

    private final SpringDataAcceptedBetRepository acceptedBets;
    private final SpringDataSettlementRepository settlements;

    public JpaSettlements(SpringDataAcceptedBetRepository acceptedBets, SpringDataSettlementRepository settlements) {
        this.acceptedBets = acceptedBets;
        this.settlements = settlements;
    }

    @Override
    @Transactional(readOnly = true)
    public List<AcceptedBet> findUnsettled(UUID matchId) {
        return acceptedBets.findUnsettled(matchId).stream().map(AcceptedBetEntity::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isSettled(UUID betId) {
        return settlements.existsById(betId);
    }

    /**
     * {@code persist}, never {@code merge}: a second settlement of a bet is a primary key
     * violation, not an update. Flushed at once so violations surface here.
     */
    @Override
    @Transactional
    public void add(Settlement settlement) {
        entityManager.persist(SettlementEntity.from(settlement));
        entityManager.flush();
    }
}
