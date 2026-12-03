package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.wallet.application.port.out.WalletSummary;

@Schema(description = "A wallet in the admin listing")
public record WalletSummaryResponse(
        UUID userId,
        @Schema(description = "Money that can be bet, 2 decimal places", example = "70.00") BigDecimal available,
        @Schema(description = "Money held for pending bets, 2 decimal places", example = "30.00") BigDecimal reserved,
        @Schema(description = "When the wallet was opened (first deposit)") Instant createdAt) {

    static WalletSummaryResponse from(WalletSummary summary) {
        return new WalletSummaryResponse(summary.userId(), summary.available(), summary.reserved(),
                summary.createdAt());
    }
}
