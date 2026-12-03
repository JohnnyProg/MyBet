package pl.betstream.settlement.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Matches as settlement sees them. Calls join the caller's {@link Transactions transaction}.
 *
 * <p>{@link #lock} serializes everything settlement does for one match (design D5): settling on
 * {@code FINISHED} and recording a late {@code bet.accepted} never run at the same time for the
 * same match, so no bet slips between them.
 */
public interface Matches {

    /**
     * Creates the match's row if missing and locks it until the transaction ends; blocks while
     * another transaction holds it.
     *
     * @return the stored result, empty while the match has not finished
     */
    Optional<String> lock(UUID matchId);

    /** Stores the result of a {@link #lock locked} match that has none yet. */
    void recordResult(UUID matchId, String result, Instant finishedAt);
}
