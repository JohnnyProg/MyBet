package pl.betstream.wallet.adapters.inbound.web;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pl.betstream.wallet.application.ConcurrentWalletUpdateException;
import pl.betstream.wallet.application.IdempotencyKeyReusedException;
import pl.betstream.wallet.application.RequestInProgressException;
import pl.betstream.wallet.application.ServiceUnavailableException;
import pl.betstream.wallet.application.port.in.Deposit;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.application.port.in.GetLedger;
import pl.betstream.wallet.application.port.in.GetWallet;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.Wallet;
import pl.betstream.wallet.domain.WalletNotFoundException;

/** Deposits and wallet reads: validation and the mapping of every refusal to problem details. */
@WebMvcTest(WalletController.class)
class WalletControllerTest {

    private static final UUID USER = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");
    private static final UUID DEPOSIT = UUID.fromString("5b0f9c1e-8f0a-4d6c-9a43-2f6f1d1b7e01");
    private static final String KEY = "6f1d2c3b-key";
    private static final Instant CREATED = Instant.parse("2026-12-03T12:00:00.123456Z");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private Deposit deposit;

    @MockitoBean
    private GetWallet getWallet;

    @MockitoBean
    private GetLedger getLedger;

    private static MockHttpServletRequestBuilder postDeposit(String user, String key, String body) {
        MockHttpServletRequestBuilder request = post("/wallets/" + user + "/deposits")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    private static MockHttpServletRequestBuilder postDeposit(String body) {
        return postDeposit(USER.toString(), KEY, body);
    }

    private ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status));
    }

    private void expect400Naming(MockHttpServletRequestBuilder request, String field) throws Exception {
        expectProblem(mvc.perform(request), 400)
                .andExpect(jsonPath("$.errors[*].field", hasItem(field)));
        verifyNoInteractions(deposit);
    }

    // --- 201 ---

    @Test
    void depositReturns201WithLocation() throws Exception {
        when(deposit.deposit(USER, KEY, new BigDecimal("100")))
                .thenReturn(new DepositResult(DEPOSIT, USER, new BigDecimal("100.00"), CREATED));

        mvc.perform(postDeposit("{\"amount\":100}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/wallets/" + USER))
                .andExpect(content().json("""
                        {"depositId":"%s","userId":"%s","amount":100.00,"createdAt":"2026-12-03T12:00:00.123456Z"}"""
                        .formatted(DEPOSIT, USER), true))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"amount\":100.00")));
        verify(deposit).deposit(eq(USER), eq(KEY), eq(new BigDecimal("100")));
    }

    // --- 400 ---

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "1.005", "1000000.01"})
    void invalidAmountIs400(String amount) throws Exception {
        expect400Naming(postDeposit("{\"amount\":" + amount + "}"), "amount");
    }

    @Test
    void missingAmountIs400() throws Exception {
        expect400Naming(postDeposit("{}"), "amount");
    }

    @Test
    void nonNumericAmountIs400() throws Exception {
        expect400Naming(postDeposit("{\"amount\":\"lots\"}"), "amount");
    }

    @Test
    void maximumAmountIsAccepted() throws Exception {
        when(deposit.deposit(any(), any(), any()))
                .thenReturn(new DepositResult(DEPOSIT, USER, new BigDecimal("1000000.00"), CREATED));

        mvc.perform(postDeposit("{\"amount\":1000000.00}")).andExpect(status().isCreated());
    }

    @Test
    void missingIdempotencyKeyIs400() throws Exception {
        expect400Naming(postDeposit(USER.toString(), null, "{\"amount\":100}"), "Idempotency-Key");
    }

    @Test
    void blankIdempotencyKeyIs400() throws Exception {
        expect400Naming(postDeposit(USER.toString(), " ", "{\"amount\":100}"), "Idempotency-Key");
    }

    @Test
    void tooLongIdempotencyKeyIs400() throws Exception {
        expect400Naming(postDeposit(USER.toString(), "k".repeat(101), "{\"amount\":100}"), "Idempotency-Key");
    }

    @Test
    void nonUuidUserIs400() throws Exception {
        expect400Naming(postDeposit("alice", KEY, "{\"amount\":100}"), "userId");
    }

    @Test
    void malformedJsonIs400() throws Exception {
        expectProblem(mvc.perform(postDeposit("{\"amount\":")), 400);
        verifyNoInteractions(deposit);
    }

    // --- 409, 422, 503 ---

    @Test
    void requestInProgressIs409() throws Exception {
        when(deposit.deposit(any(), any(), any())).thenThrow(new RequestInProgressException(KEY));

        expectProblem(mvc.perform(postDeposit("{\"amount\":100}")), 409)
                .andExpect(jsonPath("$.reason").value("REQUEST_IN_PROGRESS"));
    }

    @Test
    void concurrentUpdateIs409() throws Exception {
        when(deposit.deposit(any(), any(), any())).thenThrow(new ConcurrentWalletUpdateException(USER, null));

        expectProblem(mvc.perform(postDeposit("{\"amount\":100}")), 409)
                .andExpect(jsonPath("$.reason").value("CONCURRENT_UPDATE"));
    }

    @Test
    void reusedKeyIs422() throws Exception {
        when(deposit.deposit(any(), any(), any())).thenThrow(new IdempotencyKeyReusedException(KEY));

        expectProblem(mvc.perform(postDeposit("{\"amount\":100}")), 422);
    }

    @Test
    void redisDownIs503() throws Exception {
        when(deposit.deposit(any(), any(), any()))
                .thenThrow(new ServiceUnavailableException("Redis is unavailable", null));

        expectProblem(mvc.perform(postDeposit("{\"amount\":100}")), 503)
                .andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void unexpectedFailureIs500WithoutInternals() throws Exception {
        when(deposit.deposit(any(), any(), any())).thenThrow(new IllegalStateException("db password is hunter2"));

        expectProblem(mvc.perform(postDeposit("{\"amount\":100}")), 500)
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("hunter2"))));
    }

    // --- GET ---

    @Test
    void walletIs200WithScale2Amounts() throws Exception {
        when(getWallet.get(USER)).thenReturn(Wallet.restore(USER, new BigDecimal("70"), new BigDecimal("30"), 4));

        mvc.perform(get("/wallets/" + USER))
                .andExpect(status().isOk())
                .andExpect(content().string("""
                        {"userId":"%s","available":70.00,"reserved":30.00}""".formatted(USER)));
    }

    @Test
    void unknownWalletIs404() throws Exception {
        when(getWallet.get(USER)).thenThrow(new WalletNotFoundException(USER));

        expectProblem(mvc.perform(get("/wallets/" + USER)), 404)
                .andExpect(jsonPath("$.userId").value(USER.toString()));
    }

    @Test
    void nonUuidWalletIs400() throws Exception {
        expectProblem(mvc.perform(get("/wallets/alice")), 400)
                .andExpect(jsonPath("$.errors[*].field", hasItem("userId")));
    }

    // --- GET /wallets/{userId}/transactions ---

    @Test
    void ledgerEntriesAsJsonNewestFirst() throws Exception {
        UUID reserveId = UUID.fromString("5a6b7c8d-9e0f-4a1b-8c2d-3e4f5a6b7c8d");
        UUID depositId = UUID.fromString("6b7c8d9e-0f1a-4b2c-9d3e-4f5a6b7c8d9e");
        UUID bet = UUID.fromString("7c8d9e0f-1a2b-4c3d-8e4f-5a6b7c8d9e0f");
        when(getLedger.entries(USER, 100)).thenReturn(List.of(
                LedgerEntry.reservation(reserveId, USER, bet, new BigDecimal("30.00"),
                        Instant.parse("2026-12-03T10:01:00Z")),
                LedgerEntry.deposit(depositId, USER, new BigDecimal("100.00"), Instant.parse("2026-12-03T10:00:00Z"))));

        mvc.perform(get("/wallets/" + USER + "/transactions"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        [{"id":"%s","type":"RESERVE","amount":30.00,"betId":"%s","createdAt":"2026-12-03T10:01:00Z"},
                         {"id":"%s","type":"DEPOSIT","amount":100.00,"betId":null,"createdAt":"2026-12-03T10:00:00Z"}]
                        """.formatted(reserveId, bet, depositId), true))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"amount\":30.00")));
    }

    @Test
    void ledgerExplicitLimitIsPassedOn() throws Exception {
        when(getLedger.entries(USER, 2)).thenReturn(List.of());

        mvc.perform(get("/wallets/" + USER + "/transactions").param("limit", "2")).andExpect(status().isOk());

        verify(getLedger).entries(USER, 2);
    }

    @Test
    void ledgerOfUnknownWalletIs404() throws Exception {
        when(getLedger.entries(USER, 100)).thenThrow(new WalletNotFoundException(USER));

        expectProblem(mvc.perform(get("/wallets/" + USER + "/transactions")), 404);
    }

    @Test
    void ledgerOfNonUuidUserIs400() throws Exception {
        expectProblem(mvc.perform(get("/wallets/alice/transactions")), 400);
        verifyNoInteractions(getLedger);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "501", "ten"})
    void ledgerWithInvalidLimitIs400(String limit) throws Exception {
        expectProblem(mvc.perform(get("/wallets/" + USER + "/transactions").param("limit", limit)), 400);
        verifyNoInteractions(getLedger);
    }
}
