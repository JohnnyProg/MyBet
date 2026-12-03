package pl.betstream.wallet.application.port.in;

import java.util.List;
import pl.betstream.wallet.application.port.out.WalletSummary;

/** Lists all wallets (local demo / operator use). */
public interface ListWallets {

    int MIN_LIMIT = 1;
    int MAX_LIMIT = 500;

    /**
     * The newest wallets, newest first.
     *
     * @param limit how many at most, {@value #MIN_LIMIT}..{@value #MAX_LIMIT}
     * @throws IllegalArgumentException if {@code limit} is out of range
     */
    List<WalletSummary> recent(int limit);
}
