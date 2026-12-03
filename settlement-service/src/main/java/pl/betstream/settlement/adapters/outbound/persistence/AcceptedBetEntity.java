package pl.betstream.settlement.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import pl.betstream.settlement.domain.AcceptedBet;

/** Row of {@code accepted_bets}, the projection of {@code bet.accepted} (migration V1). Read-only here: inserted natively. */
@Entity
@Immutable
@Table(name = "accepted_bets")
public class AcceptedBetEntity {

    @Id
    @Column(name = "bet_id")
    private UUID betId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "match_id", nullable = false)
    private UUID matchId;

    @Column(nullable = false, length = 1)
    private String selection;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal stake;

    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal odds;

    @Column(name = "accepted_at", nullable = false)
    private Instant acceptedAt;

    protected AcceptedBetEntity() {
        // for JPA
    }

    AcceptedBet toDomain() {
        return new AcceptedBet(betId, userId, matchId, selection, stake, odds, acceptedAt);
    }
}
