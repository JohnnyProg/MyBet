package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.betstream.bet.application.port.in.GetLeaderboard;

/** The winners' leaderboard (Stage 5 design D8). */
@RestController
@Tag(name = "Leaderboard", description = "Users ranked by total winnings")
public class LeaderboardController {

    static final int MAX_LIMIT = 100;

    private final GetLeaderboard getLeaderboard;

    public LeaderboardController(GetLeaderboard getLeaderboard) {
        this.getLeaderboard = getLeaderboard;
    }

    @GetMapping(path = "/leaderboard", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Top winners",
            description = "Users ranked by the total payout of their won bets, highest first; equal totals in a "
                    + "fixed order. Served from Redis only; never queries the database.")
    @ApiResponse(responseCode = "200", description = "The top users; empty array before any bet was won",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = LeaderboardEntryResponse.class))))
    @ApiResponse(responseCode = "400", description = "limit is not a number between 1 and 100",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Redis (the leaderboard store) is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public List<LeaderboardEntryResponse> top(
            @Parameter(description = "How many users, 1 to 100", schema = @Schema(minimum = "1", maximum = "100",
                    defaultValue = "10"))
            @RequestParam(defaultValue = "10") @Min(1) @Max(MAX_LIMIT) int limit) {
        return getLeaderboard.top(limit).stream().map(LeaderboardEntryResponse::from).toList();
    }
}
