package pl.betstream.events;

import java.util.List;

/** Reasons wallet-service gives in a {@link WalletFundsRejectedEvent}. */
public final class RejectionReasons {

    /** The wallet's available balance is lower than the stake. */
    public static final String INSUFFICIENT_FUNDS = "INSUFFICIENT_FUNDS";
    /** The user has no wallet (never deposited). */
    public static final String WALLET_NOT_FOUND = "WALLET_NOT_FOUND";

    /** All reasons. */
    public static final List<String> ALL = List.of(INSUFFICIENT_FUNDS, WALLET_NOT_FOUND);

    private RejectionReasons() {
    }
}
