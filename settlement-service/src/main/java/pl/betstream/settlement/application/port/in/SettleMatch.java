package pl.betstream.settlement.application.port.in;

import java.util.UUID;

/** Settles the bets of a finished match. */
public interface SettleMatch {

    /**
     * Stores the match result (once) and settles every accepted bet of the match that is not
     * settled yet; each settlement and its {@code bet.settled} announcement are stored in the same
     * transaction as the result. A repeated call settles only bets accepted in between. A result
     * differing from the stored one is logged and changes nothing. The event is recorded in
     * {@code processed_events} in the same transaction; an already processed event changes nothing.
     *
     * @param result one of {@code 1}, {@code X}, {@code 2}
     * @throws IllegalArgumentException if {@code result} is not a valid result
     */
    Result finished(UUID eventId, UUID matchId, String result);

    /**
     * What the call did.
     *
     * @param duplicateEvent the event was processed before, so nothing was done
     */
    record Result(int settled, boolean conflictingResult, boolean duplicateEvent) {

        public Result(int settled, boolean conflictingResult) {
            this(settled, conflictingResult, false);
        }

        /** An already processed event. */
        public static Result duplicate() {
            return new Result(0, false, true);
        }
    }
}
