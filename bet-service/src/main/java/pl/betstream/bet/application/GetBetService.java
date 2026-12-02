package pl.betstream.bet.application;

import java.util.Objects;
import java.util.UUID;
import pl.betstream.bet.application.port.in.GetBet;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetNotFoundException;

public class GetBetService implements GetBet {

    private final PlacedBets placedBets;

    public GetBetService(PlacedBets placedBets) {
        this.placedBets = Objects.requireNonNull(placedBets, "placedBets must not be null");
    }

    @Override
    public Bet get(UUID betId) {
        return placedBets.findById(betId).orElseThrow(() -> new BetNotFoundException(betId));
    }
}
