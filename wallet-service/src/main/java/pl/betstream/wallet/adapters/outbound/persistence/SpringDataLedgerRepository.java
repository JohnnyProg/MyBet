package pl.betstream.wallet.adapters.outbound.persistence;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import pl.betstream.wallet.domain.LedgerEntryType;

interface SpringDataLedgerRepository extends JpaRepository<LedgerEntryEntity, UUID> {

    boolean existsByBetIdAndType(UUID betId, LedgerEntryType type);

    boolean existsByBetIdAndTypeIn(UUID betId, Collection<LedgerEntryType> types);

    Optional<LedgerEntryEntity> findByBetIdAndType(UUID betId, LedgerEntryType type);
}
