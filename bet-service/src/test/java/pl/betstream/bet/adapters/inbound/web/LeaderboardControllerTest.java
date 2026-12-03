package pl.betstream.bet.adapters.inbound.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.in.GetLeaderboard;
import pl.betstream.bet.application.port.out.LeaderboardEntry;

/** GET /leaderboard. */
@WebMvcTest(LeaderboardController.class)
class LeaderboardControllerTest {

    private static final UUID U = UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b");
    private static final UUID V = UUID.fromString("7c1d2e3f-4a5b-4c6d-8e7f-9a0b1c2d3e4f");

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private GetLeaderboard getLeaderboard;

    @Test
    void topWinnersWithRankAndScaleTwoWinnings() throws Exception {
        when(getLeaderboard.top(2)).thenReturn(List.of(
                new LeaderboardEntry(1, V, new BigDecimal("300.00")),
                new LeaderboardEntry(2, U, new BigDecimal("105.10"))));

        mvc.perform(get("/leaderboard").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        [{"rank":1,"userId":"%s","totalWinnings":300.00},
                         {"rank":2,"userId":"%s","totalWinnings":105.10}]""".formatted(V, U), true))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"totalWinnings\":300.00")));
    }

    @Test
    void limitDefaultsToTen() throws Exception {
        when(getLeaderboard.top(10)).thenReturn(List.of());

        mvc.perform(get("/leaderboard")).andExpect(status().isOk());

        verify(getLeaderboard).top(10);
    }

    @Test
    void emptyLeaderboardIsAnEmptyArray() throws Exception {
        when(getLeaderboard.top(10)).thenReturn(List.of());

        mvc.perform(get("/leaderboard"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-1", "ten"})
    void invalidLimitIs400ProblemDetail(String limit) throws Exception {
        mvc.perform(get("/leaderboard").param("limit", limit))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[0].field").value("limit"));
        verifyNoInteractions(getLeaderboard);
    }

    @Test
    void limitsAtTheBoundsAreAccepted() throws Exception {
        when(getLeaderboard.top(org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of());

        mvc.perform(get("/leaderboard").param("limit", "1")).andExpect(status().isOk());
        mvc.perform(get("/leaderboard").param("limit", "100")).andExpect(status().isOk());
    }

    @Test
    void redisDownIs503ProblemDetail() throws Exception {
        when(getLeaderboard.top(10)).thenThrow(new ServiceUnavailableException(
                "leaderboard cannot be read: Redis is unavailable", new RedisConnectionFailureException("down")));

        mvc.perform(get("/leaderboard"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
    }
}
