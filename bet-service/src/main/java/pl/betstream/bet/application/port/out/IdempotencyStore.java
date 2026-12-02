package pl.betstream.bet.application.port.out;

import pl.betstream.bet.application.port.in.PlaceBet.PlacementResult;

/**
 * Remembers which idempotency keys are being processed or were completed, and for which request
 * (identified by its fingerprint). All operations may throw
 * {@link pl.betstream.bet.application.ServiceUnavailableException}.
 */
public interface IdempotencyStore {

    /** Claims the key for a request, atomically across instances. */
    ClaimResult claim(String key, String fingerprint);

    /** Stores the result of the claimed request, so repeats of it replay the result. */
    void complete(String key, String fingerprint, PlacementResult result);

    /** Gives up our claim, only if the key is still claimed by this fingerprint and not completed. */
    void release(String key, String fingerprint);

    /** The outcome of {@link #claim}. */
    sealed interface ClaimResult {
    }

    /** The key was free and is now claimed by the caller. */
    record Claimed() implements ClaimResult {
    }

    /** The same request already completed with this result. */
    record Completed(PlacementResult result) implements ClaimResult {
    }

    /** The same request is still being processed. */
    record InProgress() implements ClaimResult {
    }

    /** The key belongs to a different request. */
    record Mismatch() implements ClaimResult {
    }
}
