package pl.betstream.bet.adapters.inbound.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.out.AcceptedBets;
import pl.betstream.bet.application.port.out.BetMetrics;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.application.port.out.IdempotencyStore;
import pl.betstream.bet.application.port.out.Leaderboard;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.application.port.out.OutboxRecords;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.application.port.out.RateLimiter;
import pl.betstream.bet.application.port.out.ProcessedEvents;
import pl.betstream.bet.application.port.out.Transactions;
import pl.betstream.bet.config.ApplicationConfig;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;
import pl.betstream.bet.domain.Odds;

/** Web layer with the real use cases; only the outbound ports are mocked. */
@WebMvcTest(MatchController.class)
@Import(ApplicationConfig.class)
class MatchControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private MatchRepository matchRepository;

    @MockitoBean
    private OddsCache oddsCache;

    // Needed by the bet use cases in ApplicationConfig; unused here.
    @MockitoBean
    private RateLimiter rateLimiter;

    @MockitoBean
    private IdempotencyStore idempotencyStore;

    @MockitoBean
    private PlacedBets placedBets;

    @MockitoBean
    private AcceptedBets acceptedBets;

    @MockitoBean
    private BetStatusNotifier betStatusNotifier;

    @MockitoBean
    private BetMetrics betMetrics;

    @MockitoBean
    private Leaderboard leaderboard;

    @MockitoBean
    private OutboxRecords outboxRecords;

    @MockitoBean
    private Transactions transactions;

    @MockitoBean
    private ProcessedEvents processedEvents;

    private static final UUID MATCH = UUID.fromString("0c7d2e5a-3b9f-4c11-8e2d-6a5b4c3d2e1f");

    @Test
    void listReturnsMatchesInRepositoryOrder() throws Exception {
        UUID early = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        when(matchRepository.findAllOrderedByKickoff()).thenReturn(List.of(
                Match.from(new MatchSnapshot(early, "Lions", "Tigers", Instant.parse("2026-12-02T15:00:00Z"),
                        MatchStatus.FINISHED, MatchResult.DRAW)),
                Match.from(new MatchSnapshot(late, "Bears", "Wolves", Instant.parse("2026-12-02T18:00:00Z"),
                        MatchStatus.CREATED, null))));

        mvc.perform(get("/matches"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(early.toString()))
                .andExpect(jsonPath("$[0].homeTeam").value("Lions"))
                .andExpect(jsonPath("$[0].awayTeam").value("Tigers"))
                .andExpect(jsonPath("$[0].kickoffAt").value("2026-12-02T15:00:00Z"))
                .andExpect(jsonPath("$[0].status").value("FINISHED"))
                .andExpect(jsonPath("$[0].result").value("X"))
                .andExpect(jsonPath("$[1].id").value(late.toString()))
                .andExpect(jsonPath("$[1].status").value("CREATED"))
                .andExpect(jsonPath("$[1].result").isEmpty());
    }

    @Test
    void emptyListIsEmptyArray() throws Exception {
        when(matchRepository.findAllOrderedByKickoff()).thenReturn(List.of());

        mvc.perform(get("/matches"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void oddsAreReturned() throws Exception {
        when(oddsCache.find(MATCH)).thenReturn(Optional.of(new Odds(MATCH, "1X2", new BigDecimal("2.10"),
                new BigDecimal("3.40"), new BigDecimal("3.00"), 17, Instant.parse("2026-12-02T12:00:00.123Z"))));

        mvc.perform(get("/matches/{id}/odds", MATCH))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"matchId":"0c7d2e5a-3b9f-4c11-8e2d-6a5b4c3d2e1f","market":"1X2",
                         "odds":{"1":2.10,"X":3.40,"2":3.00},"version":17,
                         "updatedAt":"2026-12-02T12:00:00.123Z"}""", true));
    }

    @Test
    void oddsAreServedWhileDatabaseFails() throws Exception {
        DataAccessResourceFailureException down = new DataAccessResourceFailureException("database unreachable");
        when(matchRepository.findById(any())).thenThrow(down);
        when(matchRepository.findAllOrderedByKickoff()).thenThrow(down);
        doThrow(down).when(matchRepository).save(any());
        when(oddsCache.find(MATCH)).thenReturn(Optional.of(new Odds(MATCH, "1X2", new BigDecimal("2.10"),
                new BigDecimal("3.40"), new BigDecimal("3.00"), 17, Instant.parse("2026-12-02T12:00:00Z"))));

        mvc.perform(get("/matches/{id}/odds", MATCH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(17));

        verifyNoInteractions(matchRepository);
    }

    @Test
    void unknownOddsAre404ProblemDetail() throws Exception {
        when(oddsCache.find(MATCH)).thenReturn(Optional.empty());

        mvc.perform(get("/matches/{id}/odds", MATCH))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Odds not found"))
                .andExpect(jsonPath("$.detail").value("no odds for match " + MATCH));
    }

    @Test
    void malformedIdIs400ProblemDetail() throws Exception {
        mvc.perform(get("/matches/not-a-uuid/odds"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400));

        verifyNoInteractions(oddsCache);
    }

    @Test
    void unavailableOddsCacheIs503ProblemDetail() throws Exception {
        when(oddsCache.find(MATCH)).thenThrow(
                new ServiceUnavailableException("odds cannot be read: Redis is unavailable", null));

        mvc.perform(get("/matches/{id}/odds", MATCH))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("odds cannot be read: Redis is unavailable; retry later"));
    }
}
