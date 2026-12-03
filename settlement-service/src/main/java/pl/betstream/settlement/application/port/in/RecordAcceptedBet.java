package pl.betstream.settlement.application.port.in;

import pl.betstream.settlement.domain.AcceptedBet;

/** Builds the projection of accepted bets. */
public interface RecordAcceptedBet {

    /**
     * Stores the bet unless already stored. When its match has already finished and the bet is not
     * settled, it is settled at once, announcement included, in the same transaction.
     */
    Outcome accepted(AcceptedBet bet);

    /** What happened to the bet. */
    enum Outcome {
        /** Stored; its match has not finished yet. */
        RECORDED,
        /** Stored and settled at once, as its match had already finished. */
        RECORDED_AND_SETTLED,
        /** A repeated delivery: the bet was stored before; nothing changed. */
        ALREADY_RECORDED
    }
}
