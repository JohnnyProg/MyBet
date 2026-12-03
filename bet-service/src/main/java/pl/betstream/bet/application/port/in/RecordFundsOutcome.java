package pl.betstream.bet.application.port.in;

import java.util.UUID;
import pl.betstream.bet.domain.RejectionReason;

/** bet-service's side of the bet saga: applies the wallet's outcome to a pending bet. */
public interface RecordFundsOutcome {

    /**
     * The wallet reserved the stake: the bet becomes {@code ACCEPTED} and {@code bet.accepted} is
     * recorded in the same transaction. A repeat (an already processed {@code eventId}, or the same
     * decision) changes nothing; a contradicting outcome is logged and ignored.
     *
     * @throws pl.betstream.bet.application.UnknownBetException if no bet has this id
     */
    void fundsReserved(UUID eventId, UUID betId);

    /**
     * The wallet could not reserve the stake: the bet becomes {@code REJECTED} with the reason. A
     * repeat (by {@code eventId} or decision) changes nothing; a contradicting outcome is logged and ignored.
     *
     * @throws pl.betstream.bet.application.UnknownBetException if no bet has this id
     */
    void fundsRejected(UUID eventId, UUID betId, RejectionReason reason);
}
