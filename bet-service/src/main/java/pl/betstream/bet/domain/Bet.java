package pl.betstream.bet.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A bet on one selection of a match's 1X2 market.
 *
 * <p>{@link #place} holds the placement rules: the match must not be finished and the cached price
 * of the selection must equal the price the client expected. Stake is greater than 0 with at most 2
 * decimal places (never rounded); stake and odds are kept at scale 2.
 *
 * <p>A bet starts {@link BetStatus#PENDING}; the wallet's outcome makes it {@link #accept accepted}
 * or {@link #reject rejected}, once and for all. A rejected bet, and only a rejected bet, carries
 * its {@link RejectionReason}. Immutable: a transition returns a new bet, a repeat returns this one.
 */
public final class Bet {

    private static final int SCALE = 2;
    private static final BigDecimal MIN_ODDS = new BigDecimal("1.01");

    private final UUID id;
    private final UUID userId;
    private final UUID matchId;
    private final MatchResult selection;
    private final BigDecimal stake;
    private final BigDecimal odds;
    private final BetStatus status;
    private final Optional<RejectionReason> rejectionReason;
    private final Instant createdAt;

    private Bet(UUID id, UUID userId, UUID matchId, MatchResult selection, BigDecimal stake, BigDecimal odds,
            BetStatus status, Optional<RejectionReason> rejectionReason, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.matchId = Objects.requireNonNull(matchId, "matchId must not be null");
        this.selection = Objects.requireNonNull(selection, "selection must not be null");
        this.stake = validStake(stake);
        this.odds = validOdds(odds);
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.rejectionReason = Objects.requireNonNull(rejectionReason, "rejectionReason must not be null");
        if ((status == BetStatus.REJECTED) != rejectionReason.isPresent()) {
            throw new IllegalArgumentException("rejectionReason must be present exactly for REJECTED bets, but bet "
                    + id + " is " + status + " with reason " + rejectionReason.map(Enum::name).orElse("none"));
        }
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    /**
     * Places a new {@link BetStatus#PENDING} bet at the cached price of {@code selection}.
     *
     * @param currentOdds the match's cached odds, empty if none
     * @throws MatchClosedException  if the match is finished
     * @throws OddsChangedException  if there are no odds, or the cached price differs numerically
     *                               from {@code expectedOdds}
     * @throws IllegalArgumentException if the stake is not greater than 0 or has more than 2 decimals
     */
    public static Bet place(UUID id, UUID userId, Match match, MatchResult selection, BigDecimal stake,
            BigDecimal expectedOdds, Optional<Odds> currentOdds, Instant now) {
        Objects.requireNonNull(match, "match must not be null");
        Objects.requireNonNull(selection, "selection must not be null");
        Objects.requireNonNull(expectedOdds, "expectedOdds must not be null");
        Objects.requireNonNull(currentOdds, "currentOdds must not be null");
        validStake(stake);
        if (match.status() == MatchStatus.FINISHED) {
            throw new MatchClosedException(match.id());
        }
        Odds odds = currentOdds.orElseThrow(() -> new OddsChangedException(match.id(), Optional.empty()));
        if (!odds.matchId().equals(match.id())) {
            throw new IllegalArgumentException("odds of match " + odds.matchId() + " used for match " + match.id());
        }
        BigDecimal price = odds.price(selection);
        if (price.compareTo(expectedOdds) != 0) {
            throw new OddsChangedException(match.id(), currentOdds);
        }
        return new Bet(id, userId, match.id(), selection, stake, price, BetStatus.PENDING, Optional.empty(), now);
    }

    /**
     * Rebuilds a stored bet.
     *
     * @throws IllegalArgumentException if {@code rejectionReason} is present for a bet that is not
     *                                  {@link BetStatus#REJECTED}, or missing for one that is
     */
    public static Bet restore(UUID id, UUID userId, UUID matchId, MatchResult selection, BigDecimal stake,
            BigDecimal odds, BetStatus status, Optional<RejectionReason> rejectionReason, Instant createdAt) {
        return new Bet(id, userId, matchId, selection, stake, odds, status, rejectionReason, createdAt);
    }

    /**
     * The wallet reserved the stake: {@code PENDING -> ACCEPTED}. An accepted bet returns itself, so
     * callers detect a repeat with {@code result == this}.
     *
     * @throws BetAlreadyDecidedException if the bet was rejected
     */
    public Bet accept() {
        return switch (status) {
            case PENDING -> new Bet(id, userId, matchId, selection, stake, odds, BetStatus.ACCEPTED,
                    Optional.empty(), createdAt);
            case ACCEPTED -> this;
            case REJECTED -> throw new BetAlreadyDecidedException(id, status, BetStatus.ACCEPTED);
        };
    }

    /**
     * The wallet could not reserve the stake: {@code PENDING -> REJECTED} with {@code reason}. A
     * rejected bet returns itself (keeping its first reason).
     *
     * @throws BetAlreadyDecidedException if the bet was accepted
     */
    public Bet reject(RejectionReason reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        return switch (status) {
            case PENDING -> new Bet(id, userId, matchId, selection, stake, odds, BetStatus.REJECTED,
                    Optional.of(reason), createdAt);
            case REJECTED -> this;
            case ACCEPTED -> throw new BetAlreadyDecidedException(id, status, BetStatus.REJECTED);
        };
    }

    private static BigDecimal validStake(BigDecimal stake) {
        Objects.requireNonNull(stake, "stake must not be null");
        if (stake.signum() <= 0) {
            throw new IllegalArgumentException("stake must be greater than 0 but was " + stake.toPlainString());
        }
        if (stake.stripTrailingZeros().scale() > SCALE) {
            throw new IllegalArgumentException(
                    "stake must have at most " + SCALE + " decimal places but was " + stake.toPlainString());
        }
        return stake.setScale(SCALE, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal validOdds(BigDecimal odds) {
        Objects.requireNonNull(odds, "odds must not be null");
        if (odds.compareTo(MIN_ODDS) < 0) {
            throw new IllegalArgumentException("odds must be at least " + MIN_ODDS + " but was " + odds.toPlainString());
        }
        return odds.setScale(SCALE, RoundingMode.HALF_UP);
    }

    public UUID id() {
        return id;
    }

    public UUID userId() {
        return userId;
    }

    public UUID matchId() {
        return matchId;
    }

    public MatchResult selection() {
        return selection;
    }

    public BigDecimal stake() {
        return stake;
    }

    public BigDecimal odds() {
        return odds;
    }

    public BetStatus status() {
        return status;
    }

    /** Present exactly when the bet is {@link BetStatus#REJECTED}. */
    public Optional<RejectionReason> rejectionReason() {
        return rejectionReason;
    }

    public Instant createdAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "Bet[id=" + id + ", userId=" + userId + ", matchId=" + matchId + ", selection=" + selection.code()
                + ", stake=" + stake + ", odds=" + odds + ", status=" + status
                + rejectionReason.map(reason -> ", rejectionReason=" + reason).orElse("") + ", createdAt=" + createdAt
                + "]";
    }
}
