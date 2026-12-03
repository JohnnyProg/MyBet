package pl.betstream.wallet.application;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.application.port.out.IdempotencyStore;

/** Same semantics as the Redis store, without TTLs. */
class InMemoryIdempotencyStore implements IdempotencyStore {

    record Entry(String fingerprint, DepositResult result) {
        boolean done() {
            return result != null;
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();
    RuntimeException claimFailure;

    @Override
    public synchronized ClaimResult claim(String key, String fingerprint) {
        if (claimFailure != null) {
            throw claimFailure;
        }
        Entry entry = entries.get(key);
        if (entry == null) {
            entries.put(key, new Entry(fingerprint, null));
            return new Claimed();
        }
        if (!entry.fingerprint().equals(fingerprint)) {
            return new Mismatch();
        }
        return entry.done() ? new Completed(entry.result()) : new InProgress();
    }

    @Override
    public synchronized void complete(String key, String fingerprint, DepositResult result) {
        entries.put(key, new Entry(fingerprint, result));
    }

    @Override
    public synchronized void release(String key, String fingerprint) {
        Entry entry = entries.get(key);
        if (entry != null && !entry.done() && entry.fingerprint().equals(fingerprint)) {
            entries.remove(key);
        }
    }

    synchronized Optional<Entry> entry(String key) {
        return Optional.ofNullable(entries.get(key));
    }

    /** Simulates a key lost from Redis (expired claim, restart without persistence). */
    synchronized void forget(String key) {
        entries.remove(key);
    }
}
