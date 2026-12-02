package pl.betstream.bet.adapters.outbound.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SpringDataBetRepository extends JpaRepository<BetEntity, UUID> {

    List<BetEntity> findByUserIdOrderByCreatedAtDescIdDesc(UUID userId);
}
