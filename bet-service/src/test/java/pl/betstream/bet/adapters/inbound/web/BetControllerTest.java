package pl.betstream.bet.adapters.inbound.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pl.betstream.bet.application.IdempotencyKeyReusedException;
import pl.betstream.bet.application.RateLimitedException;
import pl.betstream.bet.application.RequestInProgressException;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.in.GetBet;
import pl.betstream.bet.application.port.in.ListUserBets;
import pl.betstream.bet.application.port.in.PlaceBet;
import pl.betstream.bet.application.port.in.PlaceBet.PlaceBetCommand;
import pl.betstream.bet.application.port.in.PlaceBet.PlacementResult;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchClosedException;
import pl.betstream.bet.domain.MatchNotFoundException;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.Odds;
import pl.betstream.bet.domain.OddsChangedException;

/** POST /bets: header and body validation and the mapping of every refusal to problem details. */
@WebMvcTest({BetController.class, UserBetsController.class})
class BetControllerTest {

    private static final UUID USER = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");
    private static final UUID MATCH = UUID.fromString("0c7d2e5a-3b9f-4c11-8e2d-6a5b4c3d2e1f");
    private static final UUID BET = UUID.fromString("9a1c3e5f-7b2d-4f60-8c1e-3d5b7f9a1c3e");
    private static final String KEY = "6f1d2c3b-key";
    private static final String VALID_BODY = """
            {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}""".formatted(MATCH);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PlaceBet placeBet;

    @MockitoBean
    private GetBet getBet;

    @MockitoBean
    private ListUserBets listUserBets;

    private static MockHttpServletRequestBuilder postBet(String body) {
        return post("/bets")
                .header("X-User-Id", USER.toString())
                .header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private ResultActions expectProblem(ResultActions result, int status) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status));
    }

    private void expect400Naming(MockHttpServletRequestBuilder request, String field) throws Exception {
        expectProblem(mvc.perform(request), 400)
                .andExpect(jsonPath("$.errors[*].field", hasItem(field)));
        verifyNoInteractions(placeBet);
    }

    // --- 202 ---

    @Test
    void acceptedBetReturns202WithLocation() throws Exception {
        when(placeBet.place(any())).thenReturn(new PlacementResult(BET, BetStatus.PENDING));

        mvc.perform(postBet(VALID_BODY))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/bets/" + BET))
                .andExpect(content().json("""
                        {"betId":"%s","status":"PENDING"}""".formatted(BET), true));

        ArgumentCaptor<PlaceBetCommand> command = ArgumentCaptor.forClass(PlaceBetCommand.class);
        verify(placeBet).place(command.capture());
        assertThat(command.getValue()).isEqualTo(new PlaceBetCommand(USER, KEY, MATCH, MatchResult.HOME_WIN,
                new BigDecimal("50"), new BigDecimal("2.10")));
    }

    // --- 400: user identification ---

    @Test
    void missingUserHeaderIs400() throws Exception {
        expect400Naming(post("/bets").header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY), "X-User-Id");
    }

    @Test
    void malformedUserHeaderIs400() throws Exception {
        expect400Naming(post("/bets").header("X-User-Id", "alice").header("Idempotency-Key", KEY)
                .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY), "X-User-Id");
    }

    // --- 400: request validation ---

    @Test
    void missingIdempotencyKeyIs400() throws Exception {
        expect400Naming(post("/bets").header("X-User-Id", USER.toString())
                .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY), "Idempotency-Key");
    }

    @Test
    void blankIdempotencyKeyIs400() throws Exception {
        expect400Naming(post("/bets").header("X-User-Id", USER.toString()).header("Idempotency-Key", "  ")
                .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY), "Idempotency-Key");
    }

    @Test
    void tooLongIdempotencyKeyIs400() throws Exception {
        expect400Naming(post("/bets").header("X-User-Id", USER.toString()).header("Idempotency-Key", "k".repeat(101))
                .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY), "Idempotency-Key");
    }

    @Test
    void longestIdempotencyKeyIsAccepted() throws Exception {
        when(placeBet.place(any())).thenReturn(new PlacementResult(BET, BetStatus.PENDING));

        mvc.perform(post("/bets").header("X-User-Id", USER.toString()).header("Idempotency-Key", "k".repeat(100))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID_BODY))
                .andExpect(status().isAccepted());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "missing matchId       | {\"selection\":\"1\",\"stake\":50,\"expectedOdds\":2.10}                          | matchId",
            "non-UUID matchId      | {\"matchId\":\"m-1\",\"selection\":\"1\",\"stake\":50,\"expectedOdds\":2.10}       | matchId",
            "selection 3           | {\"matchId\":\"MATCH\",\"selection\":\"3\",\"stake\":50,\"expectedOdds\":2.10}     | selection",
            "missing selection     | {\"matchId\":\"MATCH\",\"stake\":50,\"expectedOdds\":2.10}                        | selection",
            "missing stake         | {\"matchId\":\"MATCH\",\"selection\":\"1\",\"expectedOdds\":2.10}                 | stake",
            "stake 0               | {\"matchId\":\"MATCH\",\"selection\":\"1\",\"stake\":0,\"expectedOdds\":2.10}      | stake",
            "negative stake        | {\"matchId\":\"MATCH\",\"selection\":\"1\",\"stake\":-5,\"expectedOdds\":2.10}     | stake",
            "stake 10.005          | {\"matchId\":\"MATCH\",\"selection\":\"1\",\"stake\":10.005,\"expectedOdds\":2.10} | stake",
            "missing expectedOdds  | {\"matchId\":\"MATCH\",\"selection\":\"1\",\"stake\":50}                          | expectedOdds",
            "expectedOdds 1.00     | {\"matchId\":\"MATCH\",\"selection\":\"1\",\"stake\":50,\"expectedOdds\":1.00}     | expectedOdds",
    })
    void invalidBodyIs400NamingTheField(String name, String body, String field) throws Exception {
        expect400Naming(postBet(body.replace("MATCH", MATCH.toString())), field);
    }

    @Test
    void invalidBodyAndHeaderAreReportedTogether() throws Exception {
        mvc.perform(post("/bets").header("X-User-Id", USER.toString()).header("Idempotency-Key", " ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_BODY.replace("\"selection\":\"1\"", "\"selection\":\"3\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("Idempotency-Key")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("selection")));
        verifyNoInteractions(placeBet);
    }

    @Test
    void malformedJsonIs400() throws Exception {
        expectProblem(mvc.perform(postBet("{not json")), 400);
        verifyNoInteractions(placeBet);
    }

    // --- 404 ---

    @Test
    void unknownMatchIs404() throws Exception {
        when(placeBet.place(any())).thenThrow(new MatchNotFoundException(MATCH));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 404)
                .andExpect(jsonPath("$.matchId").value(MATCH.toString()));
    }

    // --- 409 ---

    @Test
    void finishedMatchIs409() throws Exception {
        when(placeBet.place(any())).thenThrow(new MatchClosedException(MATCH));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 409)
                .andExpect(jsonPath("$.reason").value("MATCH_FINISHED"))
                .andExpect(jsonPath("$.matchId").value(MATCH.toString()))
                .andExpect(jsonPath("$.detail").value("match " + MATCH + " is finished and accepts no bets"));
    }

    @Test
    void changedOddsIs409WithCurrentOdds() throws Exception {
        Odds current = new Odds(MATCH, "1X2", new BigDecimal("2.30"), new BigDecimal("3.40"), new BigDecimal("3.00"),
                18, Instant.parse("2026-12-02T12:00:00Z"));
        when(placeBet.place(any())).thenThrow(new OddsChangedException(MATCH, Optional.of(current)));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 409)
                .andExpect(jsonPath("$.reason").value("ODDS_CHANGED"))
                .andExpect(jsonPath("$.version").value(18))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "\"currentOdds\":{\"1\":2.30,\"X\":3.40,\"2\":3.00}")));
    }

    @Test
    void noOddsIs409WithoutPrices() throws Exception {
        when(placeBet.place(any())).thenThrow(new OddsChangedException(MATCH, Optional.empty()));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 409)
                .andExpect(jsonPath("$.reason").value("ODDS_CHANGED"))
                .andExpect(jsonPath("$.currentOdds").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    void requestInProgressIs409() throws Exception {
        when(placeBet.place(any())).thenThrow(new RequestInProgressException(KEY));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 409)
                .andExpect(jsonPath("$.reason").value("REQUEST_IN_PROGRESS"));
    }

    // --- 422, 429, 503 ---

    @Test
    void reusedKeyIs422() throws Exception {
        when(placeBet.place(any())).thenThrow(new IdempotencyKeyReusedException(KEY));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 422);
    }

    @Test
    void rateLimitedIs429WithRetryAfter() throws Exception {
        when(placeBet.place(any())).thenThrow(new RateLimitedException(USER));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 429)
                .andExpect(header().string("Retry-After", "1"));
    }

    @Test
    void redisUnavailableIs503() throws Exception {
        when(placeBet.place(any())).thenThrow(new ServiceUnavailableException("redis down", null));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 503)
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(nullValue())));
    }

    @Test
    void unexpectedFailureIs500ProblemDetail() throws Exception {
        when(placeBet.place(any())).thenThrow(new IllegalStateException("database down"));

        expectProblem(mvc.perform(postBet(VALID_BODY)), 500)
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("database down"))));
    }
}
