package pl.betstream.bet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.betstream.bet.application.port.in.GetBet;
import pl.betstream.bet.application.port.in.PlaceBet;
import pl.betstream.bet.application.port.in.PlaceBet.PlaceBetCommand;
import pl.betstream.bet.application.port.in.PlaceBet.PlacementResult;
import pl.betstream.bet.domain.MatchResult;

@RestController
@RequestMapping(path = "/bets", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Bets", description = "Placing and reading bets")
public class BetController {

    static final String USER_HEADER = "X-User-Id";
    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final PlaceBet placeBet;
    private final GetBet getBet;

    public BetController(PlaceBet placeBet, GetBet getBet) {
        this.placeBet = placeBet;
        this.getBet = getBet;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Place a bet",
            description = "Places a bet at the current odds. Repeating a request with the same Idempotency-Key "
                    + "returns the original 202 and never creates a second bet. Rate limited per user.")
    @ApiResponse(responseCode = "202", description = "Bet accepted for processing (status PENDING)",
            headers = @Header(name = "Location", description = "/bets/{betId}"),
            content = @Content(schema = @Schema(implementation = PlaceBetResponse.class)))
    @ApiResponse(responseCode = "400", description = "Missing or invalid header or body field, named in `errors`",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "The match is not in the catalog",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "`reason` MATCH_FINISHED; ODDS_CHANGED with `currentOdds` "
            + "and `version` (absent when there are no odds); or REQUEST_IN_PROGRESS for the same key",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for a different request",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "Too many requests from this user in the current second",
            headers = @Header(name = "Retry-After", description = "Seconds to wait", schema = @Schema(type = "integer")),
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Redis is unavailable; bets are refused",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<PlaceBetResponse> place(
            @Parameter(in = ParameterIn.HEADER, required = true, description = "The betting user (UUID)")
            @RequestHeader(USER_HEADER) UUID userId,
            @Parameter(in = ParameterIn.HEADER, required = true,
                    description = "Client-chosen key, at most 100 characters (use a UUID); keys are global "
                            + "and bound to the user and body of their first request")
            @RequestHeader(IDEMPOTENCY_HEADER) @NotBlank @Size(max = 100) String idempotencyKey,
            @Valid @RequestBody PlaceBetRequest request) {
                
        PlacementResult result = placeBet.place(new PlaceBetCommand(userId, idempotencyKey, request.matchId(),
                MatchResult.fromCode(request.selection()), request.stake(), request.expectedOdds()));

        return ResponseEntity.accepted()
                .location(URI.create("/bets/" + result.betId()))
                .body(PlaceBetResponse.from(result));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a bet", description = "Follow a bet's status after placing it.")
    @ApiResponse(responseCode = "200", description = "The bet",
            content = @Content(schema = @Schema(implementation = BetResponse.class)))
    @ApiResponse(responseCode = "400", description = "The id is not a UUID",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No bet has this id",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public BetResponse get(@Parameter(description = "Bet id (UUID)") @PathVariable UUID id) {
        return BetResponse.from(getBet.get(id));
    }
}
