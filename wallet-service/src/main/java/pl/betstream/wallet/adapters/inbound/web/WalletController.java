package pl.betstream.wallet.adapters.inbound.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.betstream.wallet.application.port.in.Deposit;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.application.port.in.GetLedger;
import pl.betstream.wallet.application.port.in.GetWallet;

@RestController
@RequestMapping(path = "/wallets", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Wallets", description = "Depositing money and reading balances")
public class WalletController {

    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final Deposit deposit;
    private final GetWallet getWallet;
    private final GetLedger getLedger;

    public WalletController(Deposit deposit, GetWallet getWallet, GetLedger getLedger) {
        this.deposit = deposit;
        this.getWallet = getWallet;
        this.getLedger = getLedger;
    }

    @PostMapping(path = "/{userId}/deposits", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Deposit money",
            description = "Adds the amount to the wallet's available balance; the first deposit opens the wallet. "
                    + "Repeating a request with the same Idempotency-Key returns the original 201 and credits once.")
    @ApiResponse(responseCode = "201", description = "Deposit credited",
            headers = @Header(name = "Location", description = "/wallets/{userId}"),
            content = @Content(schema = @Schema(implementation = DepositResponse.class)))
    @ApiResponse(responseCode = "400", description = "Missing or invalid header, path or body field, named in `errors`",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "`reason` REQUEST_IN_PROGRESS for the same key, or "
            + "CONCURRENT_UPDATE when the wallet changed at the same time (nothing credited; retry with the same key)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "The Idempotency-Key was used for a different user or amount",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Redis is unavailable; deposits are refused",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<DepositResponse> deposit(
            @Parameter(description = "The wallet's user (UUID)") @PathVariable("userId") UUID userId,
            @Parameter(in = ParameterIn.HEADER, required = true,
                    description = "Client-chosen key, at most 100 characters (use a UUID); bound to the user "
                            + "and amount of its first request")
            @RequestHeader(IDEMPOTENCY_HEADER) @NotBlank @Size(max = 100) String idempotencyKey,
            @Valid @RequestBody DepositRequest request) {
        DepositResult result = deposit.deposit(userId, idempotencyKey, request.amount());
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/wallets/" + userId))
                .body(DepositResponse.from(result));
    }

    @GetMapping("/{userId}")
    @Operation(summary = "Get a wallet", description = "Available and reserved balances.")
    @ApiResponse(responseCode = "200", description = "The wallet",
            content = @Content(schema = @Schema(implementation = WalletResponse.class)))
    @ApiResponse(responseCode = "400", description = "The user id is not a UUID",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "The user has no wallet (never deposited)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public WalletResponse get(@Parameter(description = "The wallet's user (UUID)") @PathVariable("userId") UUID userId) {
        return WalletResponse.from(getWallet.get(userId));
    }

    @GetMapping("/{userId}/transactions")
    @Operation(summary = "Get a wallet's ledger",
            description = "The wallet's append-only ledger entries (deposits, reservations, payouts, losses), "
                    + "newest first.")
    @ApiResponse(responseCode = "200", description = "The entries; empty array for a wallet without entries",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = LedgerEntryResponse.class))))
    @ApiResponse(responseCode = "400", description = "The user id is not a UUID, or limit is not between 1 and 500",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "The user has no wallet (never deposited)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    public List<LedgerEntryResponse> transactions(
            @Parameter(description = "The wallet's user (UUID)") @PathVariable("userId") UUID userId,
            @Parameter(description = "How many entries at most, 1 to 500",
                    schema = @Schema(minimum = "1", maximum = "500", defaultValue = "100"))
            @RequestParam(defaultValue = "100") @Min(GetLedger.MIN_LIMIT) @Max(GetLedger.MAX_LIMIT) int limit) {
        return getLedger.entries(userId, limit).stream().map(LedgerEntryResponse::from).toList();
    }
}
