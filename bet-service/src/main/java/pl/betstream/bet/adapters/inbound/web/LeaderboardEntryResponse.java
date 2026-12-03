package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.UUID;
import pl.betstream.bet.application.port.out.LeaderboardEntry;

@Schema(description = "One user on the winners' leaderboard")
public record LeaderboardEntryResponse(
        @Schema(description = "1-based position, highest winnings first", example = "1") int rank,
        UUID userId,
        @Schema(description = "Sum of the payouts of the user's won bets, 2 decimal places", example = "105.10")
        BigDecimal totalWinnings) {

    static LeaderboardEntryResponse from(LeaderboardEntry entry) {
        return new LeaderboardEntryResponse(entry.rank(), entry.userId(), entry.totalWinnings());
    }
}
