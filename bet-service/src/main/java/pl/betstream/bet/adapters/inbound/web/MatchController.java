package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.betstream.bet.application.port.in.GetOdds;
import pl.betstream.bet.application.port.in.ListMatches;

@RestController
@RequestMapping(path = "/matches", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Matches", description = "Match catalog and live odds")
public class MatchController {

    private final ListMatches listMatches;
    private final GetOdds getOdds;

    public MatchController(ListMatches listMatches, GetOdds getOdds) {
        this.listMatches = listMatches;
        this.getOdds = getOdds;
    }

    @GetMapping
    @Operation(summary = "List all matches", description = "Ordered by kickoff time, then by id.")
    @ApiResponse(responseCode = "200", description = "All matches; empty array if none",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = MatchResponse.class))))
    public List<MatchResponse> list() {
        return listMatches.list().stream().map(MatchResponse::from).toList();
    }

    @GetMapping("/{id}/odds")
    @Operation(summary = "Get the latest odds of a match",
            description = "Served from the odds cache only; never queries the database.")
    @ApiResponse(responseCode = "200", description = "Latest odds",
            content = @Content(schema = @Schema(implementation = OddsResponse.class)))
    @ApiResponse(responseCode = "400", description = "The id is not a UUID",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No odds known for the match",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Redis (the odds cache) is unavailable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public OddsResponse odds(@Parameter(description = "Match id (UUID)") @PathVariable UUID id) {
        return OddsResponse.from(getOdds.get(id));
    }
}
