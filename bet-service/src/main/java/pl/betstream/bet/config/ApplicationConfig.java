package pl.betstream.bet.config;

import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pl.betstream.bet.application.GetBetService;
import pl.betstream.bet.application.GetLeaderboardService;
import pl.betstream.bet.application.GetOddsService;
import pl.betstream.bet.application.InspectOutboxService;
import pl.betstream.bet.application.ListUserBetsService;
import pl.betstream.bet.application.PlaceBetService;
import pl.betstream.bet.application.RecordFundsOutcomeService;
import pl.betstream.bet.application.RecordSettlementService;
import pl.betstream.bet.application.port.out.AcceptedBets;
import pl.betstream.bet.application.port.out.BetMetrics;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.application.port.out.Transactions;
import pl.betstream.bet.application.ListMatchesService;
import pl.betstream.bet.application.RecordMatchEventService;
import pl.betstream.bet.application.UpdateOddsService;
import pl.betstream.bet.application.port.out.IdempotencyStore;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.application.port.out.Leaderboard;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.application.port.out.OutboxRecords;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.application.port.out.ProcessedEvents;
import pl.betstream.bet.application.port.out.RateLimiter;

/** Wires the use cases (plain Java) to their ports' adapters. */
@Configuration
@EnableConfigurationProperties({BetsProperties.class, LeaderboardProperties.class})
public class ApplicationConfig {

    /**
     * UTC, ticking in whole microseconds: PostgreSQL stores timestamps with microsecond precision,
     * so a bet's {@code createdAt} reads back exactly as it was written into its {@code bet.placed}
     * event.
     */
    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }

    @Bean
    RecordMatchEventService recordMatchEventService(MatchRepository matches, ProcessedEvents processedEvents,
            Transactions transactions) {
        return new RecordMatchEventService(matches, processedEvents, transactions);
    }

    @Bean
    ListMatchesService listMatchesService(MatchRepository matches) {
        return new ListMatchesService(matches);
    }

    @Bean
    UpdateOddsService updateOddsService(OddsCache cache, ProcessedEvents processedEvents,
            Transactions transactions) {
        return new UpdateOddsService(cache, processedEvents, transactions);
    }

    @Bean
    GetOddsService getOddsService(OddsCache cache) {
        return new GetOddsService(cache);
    }

    @Bean
    GetLeaderboardService getLeaderboardService(Leaderboard leaderboard) {
        return new GetLeaderboardService(leaderboard);
    }

    @Bean
    PlaceBetService placeBetService(RateLimiter rateLimiter, IdempotencyStore idempotency, MatchRepository matches,
            OddsCache oddsCache, PlacedBets placedBets, BetStatusNotifier notifier, BetMetrics metrics, Clock clock) {
        return new PlaceBetService(rateLimiter, idempotency, matches, oddsCache, placedBets, notifier, metrics,
                clock);
    }

    @Bean
    RecordFundsOutcomeService recordFundsOutcomeService(PlacedBets placedBets, AcceptedBets acceptedBets,
            BetStatusNotifier notifier, ProcessedEvents processedEvents, Transactions transactions, BetMetrics metrics,
            Clock clock) {
        return new RecordFundsOutcomeService(placedBets, acceptedBets, notifier, processedEvents, transactions,
                metrics, clock);
    }

    @Bean
    RecordSettlementService recordSettlementService(PlacedBets placedBets, BetStatusNotifier notifier,
            Leaderboard leaderboard, ProcessedEvents processedEvents, Transactions transactions) {
        return new RecordSettlementService(placedBets, notifier, leaderboard, processedEvents, transactions);
    }

    @Bean
    GetBetService getBetService(PlacedBets placedBets) {
        return new GetBetService(placedBets);
    }

    @Bean
    ListUserBetsService listUserBetsService(PlacedBets placedBets) {
        return new ListUserBetsService(placedBets);
    }

    @Bean
    InspectOutboxService inspectOutboxService(OutboxRecords outboxRecords) {
        return new InspectOutboxService(outboxRecords);
    }
}
