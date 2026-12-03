package pl.betstream.wallet.application.port.out;

import java.util.Optional;
import java.util.UUID;
import pl.betstream.wallet.domain.LedgerEntry;

/** The append-only ledger. Calls join the caller's {@link Transactions transaction}. */
public interface Ledger {

    /**
     * Appends an entry; entries are never changed.
     *
     * @throws LedgerEntryAlreadyExistsException if an entry with the same id exists
     */
    void append(LedgerEntry entry);

    /** Whether the stake of this bet has been reserved. */
    boolean hasReservation(UUID betId);

    Optional<LedgerEntry> findById(UUID entryId);
}
