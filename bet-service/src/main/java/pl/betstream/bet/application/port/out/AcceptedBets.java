package pl.betstream.bet.application.port.out;

import pl.betstream.bet.domain.Bet;

/**
 * Announces accepted bets to downstream services ({@code bet.accepted}). Joins the caller's
 * {@link Transactions transaction}, so the announcement is stored together with the status change.
 */
public interface AcceptedBets {

    /** Records the announcement of an {@code ACCEPTED} bet. */
    void record(Bet bet);
}
