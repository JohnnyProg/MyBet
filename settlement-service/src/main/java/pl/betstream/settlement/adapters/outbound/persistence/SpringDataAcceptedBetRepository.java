package pl.betstream.settlement.adapters.outbound.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SpringDataAcceptedBetRepository extends JpaRepository<AcceptedBetEntity, UUID> {

    @Query("""
            SELECT b FROM AcceptedBetEntity b
            WHERE b.matchId = :matchId
              AND NOT EXISTS (SELECT s FROM SettlementEntity s WHERE s.betId = b.betId)
            ORDER BY b.acceptedAt, b.betId""")
    List<AcceptedBetEntity> findUnsettled(@Param("matchId") UUID matchId);
}
