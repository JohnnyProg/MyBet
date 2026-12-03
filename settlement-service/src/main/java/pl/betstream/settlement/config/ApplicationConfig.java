package pl.betstream.settlement.config;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pl.betstream.settlement.application.RecordAcceptedBetService;
import pl.betstream.settlement.application.SettleMatchService;
import pl.betstream.settlement.application.port.out.AcceptedBets;
import pl.betstream.settlement.application.port.out.Matches;
import pl.betstream.settlement.application.port.out.ProcessedEvents;
import pl.betstream.settlement.application.port.out.SettlementAnnouncements;
import pl.betstream.settlement.application.port.out.Settlements;
import pl.betstream.settlement.application.port.out.Transactions;

/** Wires the use cases (plain Java) to their ports' adapters. */
@Configuration
public class ApplicationConfig {

    /** UTC, ticking in whole microseconds: PostgreSQL stores timestamps with microsecond precision. */
    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }

    @Bean
    SettleMatchService settleMatchService(Matches matches, Settlements settlements,
            SettlementAnnouncements announcements, ProcessedEvents processedEvents, Transactions transactions,
            Clock clock) {
        return new SettleMatchService(matches, settlements, announcements, processedEvents, transactions, clock);
    }

    @Bean
    RecordAcceptedBetService recordAcceptedBetService(Matches matches, AcceptedBets acceptedBets,
            Settlements settlements, SettlementAnnouncements announcements, ProcessedEvents processedEvents,
            Transactions transactions, Clock clock) {
        return new RecordAcceptedBetService(matches, acceptedBets, settlements, announcements, processedEvents,
                transactions, clock);
    }
}
