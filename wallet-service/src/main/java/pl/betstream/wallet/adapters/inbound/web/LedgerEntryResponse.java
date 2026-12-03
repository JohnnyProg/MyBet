package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.wallet.domain.LedgerEntry;

@Schema(description = "One entry of a wallet's append-only ledger")
public record LedgerEntryResponse(
        UUID id,
        @Schema(allowableValues = {"DEPOSIT", "RESERVE", "PAYOUT", "SETTLEMENT_LOSS"}) String type,
        @Schema(description = "Amount, greater than 0, 2 decimal places", example = "30.00") BigDecimal amount,
        @Schema(description = "The bet the entry belongs to; null for DEPOSIT", nullable = true) UUID betId,
        Instant createdAt) {

    static LedgerEntryResponse from(LedgerEntry entry) {
        return new LedgerEntryResponse(entry.id(), entry.type().name(), entry.amount(), entry.betId().orElse(null),
                entry.createdAt());
    }
}
