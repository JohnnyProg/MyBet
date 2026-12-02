package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

@Schema(description = "A bet to place")
public record PlaceBetRequest(
        @Schema(description = "Match id (UUID)", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull UUID matchId,
        @Schema(description = "Predicted 1X2 result", allowableValues = {"1", "X", "2"},
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Pattern(regexp = "1|X|2", message = "must be one of 1, X, 2") String selection,
        @Schema(description = "Stake, greater than 0 with at most 2 decimal places", example = "50.00",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal stake,
        @Schema(description = "The price of the selection the client saw (from GET /matches/{id}/odds)",
                example = "2.10", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull @DecimalMin("1.01") BigDecimal expectedOdds) {
}
