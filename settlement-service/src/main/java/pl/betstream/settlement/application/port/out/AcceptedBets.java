package pl.betstream.settlement.application.port.out;

import java.util.Optional;
import java.util.UUID;
import pl.betstream.settlement.domain.AcceptedBet;

/** The projection of {@code bet.accepted}. Calls join the caller's {@link Transactions transaction}. */
public interface AcceptedBets {

    /**
     * Stores the bet unless one with its id exists; an existing bet is left unchanged.
     *
     * @return whether the bet was stored
     */
    boolean addIfMissing(AcceptedBet bet);

    Optional<AcceptedBet> find(UUID betId);
}
