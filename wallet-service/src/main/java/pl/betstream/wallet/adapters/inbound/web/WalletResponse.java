package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.UUID;
import pl.betstream.wallet.domain.Wallet;

@Schema(description = "A user's wallet")
public record WalletResponse(
        UUID userId,
        @Schema(description = "Money that can be bet, 2 decimal places", example = "70.00") BigDecimal available,
        @Schema(description = "Money held for pending bets, 2 decimal places", example = "30.00") BigDecimal reserved) {

    static WalletResponse from(Wallet wallet) {
        return new WalletResponse(wallet.userId(), wallet.available(), wallet.reserved());
    }
}
