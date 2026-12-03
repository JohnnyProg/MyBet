package pl.betstream.bet.adapters.outbound.stream;

import org.springframework.stereotype.Component;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.domain.Bet;

/** Placeholder until the SSE broadcaster (task 7.1) replaces it: nobody is listening yet. */
@Component
public class NoOpBetStatusNotifier implements BetStatusNotifier {

    @Override
    public void statusChanged(Bet bet) {
        // no live clients yet
    }
}
