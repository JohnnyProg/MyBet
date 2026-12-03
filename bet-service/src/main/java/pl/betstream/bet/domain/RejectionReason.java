package pl.betstream.bet.domain;

/** Why the wallet rejected a bet. */
public enum RejectionReason {
    /** The wallet's available balance was lower than the stake. */
    INSUFFICIENT_FUNDS,
    /** The user has no wallet. */
    WALLET_NOT_FOUND
}
