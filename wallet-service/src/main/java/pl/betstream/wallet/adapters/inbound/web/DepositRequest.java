package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

@Schema(description = "Money to add to the wallet's available balance")
public record DepositRequest(
        @Schema(description = "Amount, greater than 0, at most 2 decimal places and at most 1000000.00",
                example = "100.00", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive @Digits(integer = 7, fraction = 2) @DecimalMax("1000000.00") BigDecimal amount) {
}
