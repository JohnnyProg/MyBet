package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;

@Schema(description = "A deposit credited to the wallet; a replay with the same Idempotency-Key returns the same body")
public record DepositResponse(
        UUID depositId,
        UUID userId,
        @Schema(description = "Amount, 2 decimal places", example = "100.00") BigDecimal amount,
        Instant createdAt) {

    static DepositResponse from(DepositResult result) {
        return new DepositResponse(result.depositId(), result.userId(), result.amount(), result.createdAt());
    }
}
