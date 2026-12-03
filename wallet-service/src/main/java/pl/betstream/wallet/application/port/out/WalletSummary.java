package pl.betstream.wallet.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Read model of a wallet for listing: balances (scale 2) and when the wallet was opened. */
public record WalletSummary(UUID userId, BigDecimal available, BigDecimal reserved, Instant createdAt) {

    public WalletSummary {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(available, "available must not be null");
        Objects.requireNonNull(reserved, "reserved must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
