package pl.betstream.wallet.application.port.out;

import pl.betstream.wallet.application.port.in.Deposit.DepositResult;

/**
 * Remembers which idempotency keys are being processed or were completed, and for which request
 * (identified by its fingerprint). All operations may throw
 * {@link pl.betstream.wallet.application.ServiceUnavailableException}.
 */
public interface IdempotencyStore {

    /** Claims the key for a request, atomically across instances. */
    ClaimResult claim(String key, String fingerprint);

    /** Stores the result of the claimed request, so repeats of it replay the result. */
    void complete(String key, String fingerprint, DepositResult result);

    /** Gives up our claim, only if the key is still claimed by this fingerprint and not completed. */
    void release(String key, String fingerprint);

    /** The outcome of {@link #claim}. */
    sealed interface ClaimResult {
    }

    /** The key was free and is now claimed by the caller. */
    record Claimed() implements ClaimResult {
    }

    /** The same request already completed with this result. */
    record Completed(DepositResult result) implements ClaimResult {
    }

    /** The same request is still being processed. */
    record InProgress() implements ClaimResult {
    }

    /** The key belongs to a different request. */
    record Mismatch() implements ClaimResult {
    }
}
