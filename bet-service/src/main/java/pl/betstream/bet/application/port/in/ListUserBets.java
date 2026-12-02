package pl.betstream.bet.application.port.in;

import java.util.List;
import java.util.UUID;
import pl.betstream.bet.domain.Bet;

/** Lists a user's bets. */
public interface ListUserBets {

    /** The user's bets, newest first (by creation time, then by id); empty if none. */
    List<Bet> list(UUID userId);
}
