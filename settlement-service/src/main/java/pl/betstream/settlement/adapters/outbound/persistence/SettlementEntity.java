package pl.betstream.settlement.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import pl.betstream.settlement.domain.Outcome;
import pl.betstream.settlement.domain.Settlement;

/** Row of {@code settlements} (migration V1). Insert-only: the database refuses updates. */
@Entity
@Immutable
@Table(name = "settlements")
public class SettlementEntity {

    @Id
    @Column(name = "bet_id")
    private UUID betId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "match_id", nullable = false)
    private UUID matchId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 4)
    private Outcome outcome;

    @Column(nullable = false, precision = 20, scale = 2)
    private BigDecimal payout;

    @Column(name = "settled_at", nullable = false)
    private Instant settledAt;

    protected SettlementEntity() {
        // for JPA
    }

    static SettlementEntity from(Settlement settlement) {
        SettlementEntity entity = new SettlementEntity();
        entity.betId = settlement.betId();
        entity.userId = settlement.userId();
        entity.matchId = settlement.matchId();
        entity.outcome = settlement.outcome();
        entity.payout = settlement.payout();
        entity.settledAt = settlement.settledAt();
        return entity;
    }

    Settlement toDomain() {
        return new Settlement(betId, userId, matchId, outcome, payout, settledAt);
    }
}
