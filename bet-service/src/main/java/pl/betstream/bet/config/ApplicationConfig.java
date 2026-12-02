package pl.betstream.bet.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pl.betstream.bet.application.GetOddsService;
import pl.betstream.bet.application.ListMatchesService;
import pl.betstream.bet.application.RecordMatchEventService;
import pl.betstream.bet.application.UpdateOddsService;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.application.port.out.OddsCache;

/** Wires the use cases (plain Java) to their ports' adapters. */
@Configuration
public class ApplicationConfig {

    @Bean
    RecordMatchEventService recordMatchEventService(MatchRepository matches) {
        return new RecordMatchEventService(matches);
    }

    @Bean
    ListMatchesService listMatchesService(MatchRepository matches) {
        return new ListMatchesService(matches);
    }

    @Bean
    UpdateOddsService updateOddsService(OddsCache cache) {
        return new UpdateOddsService(cache);
    }

    @Bean
    GetOddsService getOddsService(OddsCache cache) {
        return new GetOddsService(cache);
    }
}
