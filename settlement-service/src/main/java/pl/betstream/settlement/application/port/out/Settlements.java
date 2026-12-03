package pl.betstream.settlement.application.port.out;

import java.util.List;
import java.util.UUID;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Settlement;

/** Settlements, at most one per bet and never changed. Calls join the caller's {@link Transactions transaction}. */
public interface Settlements {

    /** The match's accepted bets without a settlement, oldest acceptance first (then by bet id). */
    List<AcceptedBet> findUnsettled(UUID matchId);

    boolean isSettled(UUID betId);

    /**
     * Stores a settlement of an accepted bet.
     *
     * @throws RuntimeException if the bet is already settled or not in the projection; nothing is stored
     */
    void add(Settlement settlement);
}
