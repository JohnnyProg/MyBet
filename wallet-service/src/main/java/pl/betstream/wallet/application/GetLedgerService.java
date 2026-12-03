package pl.betstream.wallet.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import pl.betstream.wallet.application.port.in.GetLedger;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.WalletNotFoundException;

public class GetLedgerService implements GetLedger {

    private final Wallets wallets;
    private final Ledger ledger;

    public GetLedgerService(Wallets wallets, Ledger ledger) {
        this.wallets = Objects.requireNonNull(wallets, "wallets must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
    }

    @Override
    public List<LedgerEntry> entries(UUID userId, int limit) {
        Objects.requireNonNull(userId, "userId must not be null");
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between " + MIN_LIMIT + " and " + MAX_LIMIT);
        }
        // An empty list would be ambiguous: "no wallet" is a 404, like GET /wallets/{userId}.
        if (wallets.find(userId).isEmpty()) {
            throw new WalletNotFoundException(userId);
        }
        return ledger.entriesOf(userId, limit);
    }
}
