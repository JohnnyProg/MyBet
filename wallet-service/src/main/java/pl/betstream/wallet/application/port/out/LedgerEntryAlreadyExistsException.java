package pl.betstream.wallet.application.port.out;

import java.util.UUID;

/** A ledger entry with this id is already stored. The surrounding transaction is rolled back. */
public class LedgerEntryAlreadyExistsException extends RuntimeException {

    private final UUID entryId;

    public LedgerEntryAlreadyExistsException(UUID entryId, Throwable cause) {
        super("ledger entry " + entryId + " already exists", cause);
        this.entryId = entryId;
    }

    public UUID entryId() {
        return entryId;
    }
}
