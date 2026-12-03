package pl.betstream.bet.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.RejectionReason;

/** Row of {@code bets} (migrations V2, V3). Mapped to and from {@link Bet}; JPA stays out of the domain. */
@Entity
@Table(name = "bets")
public class BetEntity {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "match_id", nullable = false)
    private UUID matchId;

    /** 1X2 code. */
    @Column(nullable = false, length = 1)
    private String selection;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal stake;

    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal odds;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BetStatus status;

    /** Set exactly when {@code status} is {@code REJECTED}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "rejection_reason", length = 32)
    private RejectionReason rejectionReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Optimistic lock: two decisions on one bet never overwrite each other; inserts start at 0. */
    @Version
    @Column(nullable = false)
    private long version;

    protected BetEntity() {
        // for JPA
    }

    static BetEntity from(Bet bet) {
        BetEntity entity = new BetEntity();
        entity.id = bet.id();
        entity.userId = bet.userId();
        entity.matchId = bet.matchId();
        entity.selection = bet.selection().code();
        entity.stake = bet.stake();
        entity.odds = bet.odds();
        entity.status = bet.status();
        entity.rejectionReason = bet.rejectionReason().orElse(null);
        entity.createdAt = bet.createdAt();
        return entity;
    }

    /** Copies the decision of {@code bet}; the version is left to JPA. */
    void applyStatus(Bet bet) {
        this.status = bet.status();
        this.rejectionReason = bet.rejectionReason().orElse(null);
    }

    Bet toDomain() {
        return Bet.restore(id, userId, matchId, MatchResult.fromCode(selection), stake, odds, status,
                Optional.ofNullable(rejectionReason), createdAt);
    }
}
