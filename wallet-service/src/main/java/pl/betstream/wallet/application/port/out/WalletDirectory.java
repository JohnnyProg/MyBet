package pl.betstream.wallet.application.port.out;

import java.util.List;

/**
 * Read-only listing of all wallets, for inspection. Separate from {@link Wallets}, which serves the
 * write path and works on the domain {@code Wallet}.
 */
public interface WalletDirectory {

    /** At most {@code limit} wallets, newest first (by opening time, then by user id). */
    List<WalletSummary> findRecent(int limit);
}
