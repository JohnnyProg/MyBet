package pl.betstream.bet.application.port.in;

import java.math.BigDecimal;
import java.util.UUID;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.UnknownBetException;
import pl.betstream.bet.domain.BetOutcome;

/** bet-service's side of settlement: an accepted bet becomes {@code WON} or {@code LOST}. */
public interface RecordSettlement {

    /**
     * Settles the bet with settlement-service's outcome and payout, announces the change to live
     * clients and, for a win, counts the payout on the leaderboard (once per bet). A repeat (an
     * already processed {@code eventId}, or an already settled bet) changes nothing but still makes
     * sure a win is counted; a contradiction, or a bet that is not
     * accepted, is logged and ignored.
     *
     * @throws UnknownBetException         if no bet has this id
     * @throws ServiceUnavailableException if the leaderboard cannot be updated (the status is already stored)
     * @throws IllegalArgumentException    if the payout does not fit the outcome
     */
    void settled(UUID eventId, UUID betId, BetOutcome outcome, BigDecimal payout);
}
