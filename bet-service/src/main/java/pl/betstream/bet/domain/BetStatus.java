package pl.betstream.bet.domain;

/** Lifecycle of a bet. Stage 4 adds {@code ACCEPTED} and {@code REJECTED}. */
public enum BetStatus {
    /** Placed and waiting for the wallet to reserve the stake. */
    PENDING
}
