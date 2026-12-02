package pl.betstream.bet.adapters.outbound.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchStatus;

/** Row of {@code matches} (migration V1). Mapped to and from {@link Match}; JPA stays out of the domain. */
@Entity
@Table(name = "matches")
public class MatchEntity {

    @Id
    private UUID id;

    @Column(name = "home_team", nullable = false, length = 100)
    private String homeTeam;

    @Column(name = "away_team", nullable = false, length = 100)
    private String awayTeam;

    @Column(name = "kickoff_at", nullable = false)
    private Instant kickoffAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private MatchStatus status;

    /** 1X2 code, {@code null} unless finished. */
    @Column(length = 1)
    private String result;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MatchEntity() {
        // for JPA
    }

    MatchEntity(UUID id) {
        this.id = id;
    }

    void copyFrom(Match match, Instant now) {
        this.homeTeam = match.homeTeam();
        this.awayTeam = match.awayTeam();
        this.kickoffAt = match.kickoffAt();
        this.status = match.status();
        this.result = match.result().map(MatchResult::code).orElse(null);
        this.updatedAt = now;
    }

    Match toDomain() {
        return Match.restore(id, homeTeam, awayTeam, kickoffAt, status,
                result == null ? null : MatchResult.fromCode(result));
    }
}
