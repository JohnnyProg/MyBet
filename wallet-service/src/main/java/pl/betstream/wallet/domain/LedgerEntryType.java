package pl.betstream.wallet.domain;

/** Kind of balance change a ledger entry records. */
public enum LedgerEntryType {
    /** Money added to {@code available}. */
    DEPOSIT,
    /** A bet's stake moved from {@code available} to {@code reserved}. */
    RESERVE,
    /**
     * A bet won: its reserved stake was released and the payout (the entry's amount) added to
     * {@code available}. One entry records both, so {@code reserved} drops by the bet's
     * {@link #RESERVE} amount, not by this entry's amount.
     */
    PAYOUT,
    /** A bet lost: its reserved stake (the entry's amount) left {@code reserved} for good. */
    SETTLEMENT_LOSS
}
