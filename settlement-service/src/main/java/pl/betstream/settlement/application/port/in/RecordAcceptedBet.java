package pl.betstream.settlement.application.port.in;

import java.util.UUID;
import pl.betstream.settlement.domain.AcceptedBet;

/** Builds the projection of accepted bets. */
public interface RecordAcceptedBet {

    /**
     * Stores the bet unless already stored. When its match has already finished and the bet is not
     * settled, it is settled at once, announcement included, in the same transaction. The event is
     * recorded in {@code processed_events} in that transaction; an already processed event changes
     * nothing.
     */
    Outcome accepted(UUID eventId, AcceptedBet bet);

    /** What happened to the bet. */
    enum Outcome {
        /** Stored; its match has not finished yet. */
        RECORDED,
        /** Stored and settled at once, as its match had already finished. */
        RECORDED_AND_SETTLED,
        /** A repeated delivery: the bet was stored before; nothing changed. */
        ALREADY_RECORDED,
        /** The event ({@code eventId}) was processed before; nothing changed. */
        DUPLICATE_EVENT
    }
}
