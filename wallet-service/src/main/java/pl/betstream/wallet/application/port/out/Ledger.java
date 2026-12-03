package pl.betstream.wallet.application.port.out;

import java.util.List;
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

    /** The {@code RESERVE} entry of this bet, if its stake was reserved. */
    Optional<LedgerEntry> findReservation(UUID betId);

    /** Whether this bet has been settled: it has a {@code PAYOUT} or {@code SETTLEMENT_LOSS} entry. */
    boolean hasSettlement(UUID betId);

    Optional<LedgerEntry> findById(UUID entryId);

    /** At most {@code limit} entries of the wallet, newest first (by creation time, then by id); read-only. */
    List<LedgerEntry> entriesOf(UUID walletId, int limit);
}
