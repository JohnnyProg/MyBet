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
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.betstream.wallet.application.port.in.ListWallets;

/** All wallets, for the Admin / X-Ray UI to find users (Stage 5b design D3). */
@RestController
@Tag(name = "Admin", description = "Read-only inspection of internal state. Unauthenticated: local demo use only")
public class AdminWalletsController {

    private final ListWallets listWallets;

    public AdminWalletsController(ListWallets listWallets) {
        this.listWallets = listWallets;
    }

    @GetMapping(path = "/admin/wallets", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "All wallets",
            description = "Every wallet with its balances, newest first. Read-only. "
                    + "Unauthenticated: meant for local demo use only.")
    @ApiResponse(responseCode = "200", description = "The wallets; empty array if nobody has deposited",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = WalletSummaryResponse.class))))
    @ApiResponse(responseCode = "400", description = "limit is not a number between 1 and 500",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public List<WalletSummaryResponse> list(
            @Parameter(description = "How many wallets at most, 1 to 500",
                    schema = @Schema(minimum = "1", maximum = "500", defaultValue = "100"))
            @RequestParam(defaultValue = "100") @Min(ListWallets.MIN_LIMIT) @Max(ListWallets.MAX_LIMIT) int limit) {
        return listWallets.recent(limit).stream().map(WalletSummaryResponse::from).toList();
    }
}
