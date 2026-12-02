package pl.betstream.bet.adapters.inbound.web;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.bet.application.port.in.GetBet;
import pl.betstream.bet.application.port.in.ListUserBets;
import pl.betstream.bet.application.port.in.PlaceBet;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetNotFoundException;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;

/** GET /bets/{id} and GET /users/{id}/bets. */
@WebMvcTest({BetController.class, UserBetsController.class})
class BetQueryControllersTest {

    private static final UUID USER = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");
    private static final UUID MATCH = UUID.fromString("0c7d2e5a-3b9f-4c11-8e2d-6a5b4c3d2e1f");
    private static final UUID BET = UUID.fromString("9a1c3e5f-7b2d-4f60-8c1e-3d5b7f9a1c3e");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private PlaceBet placeBet;

    @MockitoBean
    private GetBet getBet;

    @MockitoBean
    private ListUserBets listUserBets;

    private static Bet bet(UUID id, String stake, String odds, String createdAt) {
        return Bet.restore(id, USER, MATCH, MatchResult.HOME_WIN, new BigDecimal(stake), new BigDecimal(odds),
                BetStatus.PENDING, Instant.parse(createdAt));
    }

    @Test
    void existingBetIsReturnedWithScaleTwoAmounts() throws Exception {
        when(getBet.get(BET)).thenReturn(bet(BET, "50", "2.1", "2026-12-02T12:00:00.123Z"));

        mvc.perform(get("/bets/{id}", BET))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {"id":"%s","userId":"%s","matchId":"%s","selection":"1","stake":50.00,"odds":2.10,
                         "status":"PENDING","createdAt":"2026-12-02T12:00:00.123Z"}""".formatted(BET, USER, MATCH),
                        true))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"stake\":50.00,\"odds\":2.10")));
    }

    @Test
    void unknownBetIs404ProblemDetail() throws Exception {
        when(getBet.get(BET)).thenThrow(new BetNotFoundException(BET));

        mvc.perform(get("/bets/{id}", BET))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Bet not found"))
                .andExpect(jsonPath("$.betId").value(BET.toString()));
    }

    @Test
    void malformedBetIdIs400ProblemDetail() throws Exception {
        mvc.perform(get("/bets/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("id"));
        verifyNoInteractions(getBet);
    }

    @Test
    void userBetsKeepNewestFirstOrder() throws Exception {
        UUID older = UUID.randomUUID();
        UUID newer = UUID.randomUUID();
        when(listUserBets.list(USER)).thenReturn(List.of(
                bet(newer, "10", "3.40", "2026-12-02T13:00:00Z"),
                bet(older, "50", "2.10", "2026-12-02T12:00:00Z")));

        mvc.perform(get("/users/{id}/bets", USER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(newer.toString()))
                .andExpect(jsonPath("$[1].id").value(older.toString()))
                .andExpect(jsonPath("$[0].stake").value(10.00));
    }

    @Test
    void userWithoutBetsGetsEmptyArray() throws Exception {
        when(listUserBets.list(USER)).thenReturn(List.of());

        mvc.perform(get("/users/{id}/bets", USER))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", true));
    }

    @Test
    void malformedUserIdIs400ProblemDetail() throws Exception {
        mvc.perform(get("/users/alice/bets"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoInteractions(listUserBets);
    }
}
