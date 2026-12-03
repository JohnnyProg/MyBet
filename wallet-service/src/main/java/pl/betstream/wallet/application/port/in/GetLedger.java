package pl.betstream.wallet.application.port.in;

import java.util.List;
import java.util.UUID;
import pl.betstream.wallet.domain.LedgerEntry;

/** Reads a wallet's ledger. */
public interface GetLedger {

    int MIN_LIMIT = 1;
    int MAX_LIMIT = 500;

    /**
     * The wallet's newest ledger entries, newest first.
     *
     * @param limit how many at most, {@value #MIN_LIMIT}..{@value #MAX_LIMIT}
     * @throws pl.betstream.wallet.domain.WalletNotFoundException if the user has no wallet
     * @throws IllegalArgumentException if {@code limit} is out of range
     */
    List<LedgerEntry> entries(UUID userId, int limit);
}
