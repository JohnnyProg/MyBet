package pl.betstream.wallet.adapters.inbound.web;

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
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.betstream.wallet.application.port.in.InspectOutbox;
import pl.betstream.wallet.application.port.out.OutboxState;

/** Read-only view of the outbox for the Admin / X-Ray UI (Stage 5b design D2). */
@RestController
@Tag(name = "Admin", description = "Read-only inspection of internal state. Unauthenticated: local demo use only")
public class AdminOutboxController {

    private final InspectOutbox inspectOutbox;

    public AdminOutboxController(InspectOutbox inspectOutbox) {
        this.inspectOutbox = inspectOutbox;
    }

    @GetMapping(path = "/admin/outbox", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Recent outbox records",
            description = "wallet-service's transactional outbox, newest first. Read-only; never affects the relay. "
                    + "Unauthenticated: meant for local demo use only.")
    @ApiResponse(responseCode = "200", description = "The records; empty array if there are none",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = OutboxRecordResponse.class))))
    @ApiResponse(responseCode = "400", description = "limit is not a number between 1 and 500, or status is not "
            + "PENDING or SENT",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public List<OutboxRecordResponse> recent(
            @Parameter(description = "Only records in this state; all if omitted")
            @RequestParam(required = false) OutboxState status,
            @Parameter(description = "How many records at most, 1 to 500",
                    schema = @Schema(minimum = "1", maximum = "500", defaultValue = "50"))
            @RequestParam(defaultValue = "50") @Min(InspectOutbox.MIN_LIMIT) @Max(InspectOutbox.MAX_LIMIT) int limit) {
        return inspectOutbox.recent(Optional.ofNullable(status), limit).stream()
                .map(OutboxRecordResponse::from).toList();
    }
}
