package pl.betstream.settlement.adapters.outbound.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.settlement.application.port.out.AcceptedBets;
import pl.betstream.settlement.domain.AcceptedBet;

/** {@link AcceptedBets} on {@code accepted_bets} of settlement_db. */
@Repository
public class JpaAcceptedBets implements AcceptedBets {

    @PersistenceContext
    private EntityManager entityManager;

    private final SpringDataAcceptedBetRepository bets;

    public JpaAcceptedBets(SpringDataAcceptedBetRepository bets) {
        this.bets = bets;
    }

    /** {@code INSERT … ON CONFLICT DO NOTHING}: safe when the same bet arrives twice, even concurrently. */
    @Override
    @Transactional
    public boolean addIfMissing(AcceptedBet bet) {
        int inserted = entityManager.createNativeQuery("""
                        INSERT INTO accepted_bets (bet_id, user_id, match_id, selection, stake, odds, accepted_at)
                        VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7) ON CONFLICT (bet_id) DO NOTHING""")
                .setParameter(1, bet.betId())
                .setParameter(2, bet.userId())
                .setParameter(3, bet.matchId())
                .setParameter(4, bet.selection())
                .setParameter(5, bet.stake())
                .setParameter(6, bet.odds())
                .setParameter(7, Timestamp.from(bet.acceptedAt()))
                .executeUpdate();
        return inserted == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AcceptedBet> find(UUID betId) {
        return bets.findById(betId).map(AcceptedBetEntity::toDomain);
    }
}
