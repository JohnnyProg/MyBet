package pl.betstream.settlement.adapters.outbound.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SpringDataSettlementRepository extends JpaRepository<SettlementEntity, UUID> {
}
