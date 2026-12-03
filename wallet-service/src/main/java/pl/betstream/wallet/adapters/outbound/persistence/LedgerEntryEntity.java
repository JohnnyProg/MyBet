package pl.betstream.wallet.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;

/** Row of {@code transactions}, the ledger (migration V1). Insert-only: the database refuses updates. */
@Entity
@Immutable
@Table(name = "transactions")
public class LedgerEntryEntity {

    @Id
    private UUID id;

    @Column(name = "wallet_id", nullable = false)
    private UUID walletId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private LedgerEntryType type;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "bet_id")
    private UUID betId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected LedgerEntryEntity() {
        // for JPA
    }

    static LedgerEntryEntity from(LedgerEntry entry) {
        LedgerEntryEntity entity = new LedgerEntryEntity();
        entity.id = entry.id();
        entity.walletId = entry.userId();
        entity.type = entry.type();
        entity.amount = entry.amount();
        entity.betId = entry.betId().orElse(null);
        entity.createdAt = entry.createdAt();
        return entity;
    }

    LedgerEntry toDomain() {
        return new LedgerEntry(id, walletId, type, amount, Optional.ofNullable(betId), createdAt);
    }
}
