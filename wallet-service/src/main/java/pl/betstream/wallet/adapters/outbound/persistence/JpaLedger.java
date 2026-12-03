package pl.betstream.wallet.adapters.outbound.persistence;

import jakarta.persistence.EntityExistsException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.LedgerEntryAlreadyExistsException;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;

/** {@link Ledger} on {@code transactions} of wallet_db. */
@Repository
public class JpaLedger implements Ledger {

    private static final String PRIMARY_KEY = "transactions_pkey";

    @PersistenceContext
    private EntityManager entityManager;

    private final SpringDataLedgerRepository entries;

    public JpaLedger(SpringDataLedgerRepository entries) {
        this.entries = entries;
    }

    /**
     * {@code persist}, never {@code merge}: an existing id is a primary key violation, reported as
     * {@link LedgerEntryAlreadyExistsException}. Flushed at once so violations surface here.
     */
    @Override
    @Transactional
    public void append(LedgerEntry entry) {
        try {
            entityManager.persist(LedgerEntryEntity.from(entry));
            entityManager.flush();
        } catch (EntityExistsException e) {
            throw new LedgerEntryAlreadyExistsException(entry.id(), e);
        } catch (PersistenceException e) {
            if (e instanceof ConstraintViolationException violation
                    && PRIMARY_KEY.equals(violation.getConstraintName())) {
                throw new LedgerEntryAlreadyExistsException(entry.id(), e);
            }
            throw e;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasReservation(UUID betId) {
        return entries.existsByBetIdAndType(betId, LedgerEntryType.RESERVE);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LedgerEntry> findReservation(UUID betId) {
        return entries.findByBetIdAndType(betId, LedgerEntryType.RESERVE).map(LedgerEntryEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasSettlement(UUID betId) {
        return entries.existsByBetIdAndTypeIn(betId,
                EnumSet.of(LedgerEntryType.PAYOUT, LedgerEntryType.SETTLEMENT_LOSS));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<LedgerEntry> findById(UUID entryId) {
        return entries.findById(entryId).map(LedgerEntryEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LedgerEntry> entriesOf(UUID walletId, int limit) {
        return entries.findByWalletIdOrderByCreatedAtDescIdDesc(walletId, PageRequest.of(0, limit)).stream()
                .map(LedgerEntryEntity::toDomain).toList();
    }
}
