package pl.betstream.bet.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.bet.domain.Bet;

/** Placed bets in bet-service's own database, written together with their {@code bet.placed} event. */
public interface PlacedBets {

    /**
     * Stores a new bet and its {@code bet.placed} outbox record in one transaction: both or neither.
     *
     * @throws BetAlreadyExistsException if a bet with the same id exists; nothing is written
     */
    void add(Bet bet);

    /**
     * Stores the bet's new status (and rejection reason or payout). Joins the caller's {@link Transactions
     * transaction}; fails if the bet was changed by another transaction since this one read it.
     *
     * @throws IllegalStateException if the bet does not exist
     */
    void updateStatus(Bet bet);

    Optional<Bet> findById(UUID betId);

    /** The user's bets, newest first (by creation time, then by id). */
    List<Bet> findByUser(UUID userId);
}
