package pl.betstream.bet.adapters.inbound.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.bet.domain.Bet;

@Schema(description = "A placed bet")
public record BetResponse(
        UUID id,
        UUID userId,
        UUID matchId,
        @Schema(allowableValues = {"1", "X", "2"}) String selection,
        @Schema(description = "Stake, 2 decimal places", example = "50.00") BigDecimal stake,
        @Schema(description = "Price the bet was placed at, 2 decimal places", example = "2.10") BigDecimal odds,
        @Schema(description = "PENDING until the wallet decides; then ACCEPTED (stake reserved) or REJECTED; "
                + "an accepted bet becomes WON or LOST when its match finishes",
                allowableValues = {"PENDING", "ACCEPTED", "REJECTED", "WON", "LOST"}) String status,
        @Schema(description = "Why the wallet rejected the bet; present only when status is REJECTED",
                allowableValues = {"INSUFFICIENT_FUNDS", "WALLET_NOT_FOUND"},
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @JsonInclude(JsonInclude.Include.NON_NULL) String rejectionReason,
        @Schema(description = "What the bet paid, 2 decimal places (0.00 when lost); present only when status is "
                + "WON or LOST", example = "105.00", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal payout,
        Instant createdAt) {

    public static BetResponse from(Bet bet) {
        return new BetResponse(bet.id(), bet.userId(), bet.matchId(), bet.selection().code(), bet.stake(),
                bet.odds(), bet.status().name(), bet.rejectionReason().map(Enum::name).orElse(null),
                bet.payout().orElse(null), bet.createdAt());
    }
}
