package pl.betstream.bet.application.port.in;

import java.util.UUID;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetNotFoundException;

/** Reads one placed bet. */
public interface GetBet {

    /** @throws BetNotFoundException if no bet has this id */
    Bet get(UUID betId);
}
