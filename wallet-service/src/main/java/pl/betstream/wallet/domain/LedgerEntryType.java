package pl.betstream.wallet.domain;

/** Kind of balance change a ledger entry records. */
public enum LedgerEntryType {
    /** Money added to {@code available}. */
    DEPOSIT,
    /** A bet's stake moved from {@code available} to {@code reserved}. */
    RESERVE
}
