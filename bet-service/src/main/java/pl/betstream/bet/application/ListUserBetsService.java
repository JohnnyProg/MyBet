package pl.betstream.bet.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import pl.betstream.bet.application.port.in.ListUserBets;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.domain.Bet;

public class ListUserBetsService implements ListUserBets {

    private final PlacedBets placedBets;

    public ListUserBetsService(PlacedBets placedBets) {
        this.placedBets = Objects.requireNonNull(placedBets, "placedBets must not be null");
    }

    @Override
    public List<Bet> list(UUID userId) {
        return placedBets.findByUser(userId);
    }
}
