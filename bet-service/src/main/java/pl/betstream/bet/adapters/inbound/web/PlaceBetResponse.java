package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import pl.betstream.bet.application.port.in.PlaceBet.PlacementResult;

@Schema(description = "A bet accepted for processing; follow it with GET /bets/{betId}")
public record PlaceBetResponse(
        UUID betId,
        @Schema(allowableValues = {"PENDING"}) String status) {

    static PlaceBetResponse from(PlacementResult result) {
        return new PlaceBetResponse(result.betId(), result.status().name());
    }
}
