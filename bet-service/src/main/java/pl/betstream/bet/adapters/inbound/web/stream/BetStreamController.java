package pl.betstream.bet.adapters.inbound.web.stream;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pl.betstream.bet.adapters.inbound.web.BetResponse;

/** Live bet status changes as Server-Sent Events (design D11). */
@RestController
@Tag(name = "Bets")
public class BetStreamController {

    private final SseBetStatusBroadcaster broadcaster;

    public BetStreamController(SseBetStatusBroadcaster broadcaster) {
        this.broadcaster = broadcaster;
    }

    @GetMapping(path = "/bets/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Stream bet status changes",
            description = "Server-Sent Events: one `bet-status` event (id = bet id, data = the bet as JSON) each time "
                    + "a bet is placed, the wallet accepts or rejects it, or it is settled WON or LOST (with its payout). Only changes after connecting are sent; "
                    + "`:keep-alive` comments keep idle connections open. The connection closes after "
                    + "`betstream.stream.timeout` (default 30 min); `EventSource` clients reconnect on their own.")
    @ApiResponse(responseCode = "200", description = "The event stream",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
                    schema = @Schema(implementation = BetResponse.class)))
    @ApiResponse(responseCode = "400", description = "userId is not a UUID",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public SseEmitter stream(@Parameter(description = "Only this user's bets (UUID); all bets if omitted")
            @RequestParam(required = false) UUID userId) {
        return broadcaster.subscribe(Optional.ofNullable(userId));
    }
}
