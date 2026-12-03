package pl.betstream.bet.domain;

/** Lifecycle of a bet: {@code PENDING} until the wallet decides, then {@code ACCEPTED} or {@code REJECTED} for good. */
public enum BetStatus {
    /** Placed and waiting for the wallet to reserve the stake. */
    PENDING,
    /** The wallet reserved the stake. */
    ACCEPTED,
    /** The wallet could not reserve the stake; see the bet's {@link RejectionReason}. */
    REJECTED
}
