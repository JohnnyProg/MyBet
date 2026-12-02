package pl.betstream.bet.adapters.inbound.web;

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
        @Schema(allowableValues = {"PENDING"}) String status,
        Instant createdAt) {

    static BetResponse from(Bet bet) {
        return new BetResponse(bet.id(), bet.userId(), bet.matchId(), bet.selection().code(), bet.stake(),
                bet.odds(), bet.status().name(), bet.createdAt());
    }
}
