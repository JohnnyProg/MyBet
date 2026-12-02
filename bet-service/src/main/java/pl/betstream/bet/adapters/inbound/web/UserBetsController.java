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
import pl.betstream.bet.application.port.in.ListUserBets;

@RestController
@RequestMapping(path = "/users", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Bets")
public class UserBetsController {

    private final ListUserBets listUserBets;

    public UserBetsController(ListUserBets listUserBets) {
        this.listUserBets = listUserBets;
    }

    @GetMapping("/{id}/bets")
    @Operation(summary = "List a user's bets", description = "Newest first (by creation time, then by id).")
    @ApiResponse(responseCode = "200", description = "The user's bets; empty array if none",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = BetResponse.class))))
    @ApiResponse(responseCode = "400", description = "The id is not a UUID",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public List<BetResponse> list(@Parameter(description = "User id (UUID)") @PathVariable UUID id) {
        return listUserBets.list(id).stream().map(BetResponse::from).toList();
    }
}
