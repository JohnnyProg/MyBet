package pl.betstream.bet.domain;

/**
 * Lifecycle of a bet: {@code PENDING} until the wallet decides, then {@code ACCEPTED} or
 * {@code REJECTED}; an accepted bet is settled {@code WON} or {@code LOST} when its match finishes.
 * {@code REJECTED}, {@code WON} and {@code LOST} are final.
 */
public enum BetStatus {
    /** Placed and waiting for the wallet to reserve the stake. */
    PENDING,
    /** The wallet reserved the stake. */
    ACCEPTED,
    /** The wallet could not reserve the stake; see the bet's {@link RejectionReason}. */
    REJECTED,
    /** Settled: the selection was the result; see the bet's payout. */
    WON,
    /** Settled: the selection was not the result; the payout is 0. */
    LOST
}
