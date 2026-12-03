package pl.betstream.wallet.application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.LedgerEntryAlreadyExistsException;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;

/** Same semantics as the JPA adapter, including one reservation and one settlement per bet. */
class InMemoryLedger implements Ledger, InMemoryTransactions.Participant {

    private Map<UUID, LedgerEntry> entries = new LinkedHashMap<>();

    @Override
    public void append(LedgerEntry entry) {
        if (entries.containsKey(entry.id())) {
            throw new LedgerEntryAlreadyExistsException(entry.id(), null);
        }
        if (entry.type() == LedgerEntryType.RESERVE && hasReservation(entry.betId().orElseThrow())) {
            throw new IllegalStateException("stake of bet " + entry.betId().orElseThrow() + " already reserved");
        }
        if (isSettlement(entry) && hasSettlement(entry.betId().orElseThrow())) {
            throw new IllegalStateException("bet " + entry.betId().orElseThrow() + " already settled");
        }
        entries.put(entry.id(), entry);
    }

    private static boolean isSettlement(LedgerEntry entry) {
        return entry.type() == LedgerEntryType.PAYOUT || entry.type() == LedgerEntryType.SETTLEMENT_LOSS;
    }

    @Override
    public Optional<LedgerEntry> findReservation(UUID betId) {
        return entries.values().stream()
                .filter(e -> e.type() == LedgerEntryType.RESERVE && e.betId().equals(Optional.of(betId)))
                .findFirst();
    }

    @Override
    public boolean hasSettlement(UUID betId) {
        return entries.values().stream().anyMatch(e -> isSettlement(e) && e.betId().equals(Optional.of(betId)));
    }

    @Override
    public boolean hasReservation(UUID betId) {
        return entries.values().stream()
                .anyMatch(e -> e.type() == LedgerEntryType.RESERVE && e.betId().equals(Optional.of(betId)));
    }

    @Override
    public Optional<LedgerEntry> findById(UUID entryId) {
        return Optional.ofNullable(entries.get(entryId));
    }

    @Override
    public List<LedgerEntry> entriesOf(UUID walletId, int limit) {
        return entries.values().stream()
                .filter(e -> e.userId().equals(walletId))
                .sorted(Comparator.comparing(LedgerEntry::createdAt).thenComparing(LedgerEntry::id).reversed())
                .limit(limit)
                .toList();
    }

    List<LedgerEntry> entries() {
        return new ArrayList<>(entries.values());
    }

    @Override
    public Object snapshot() {
        return new LinkedHashMap<>(entries);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void restore(Object snapshot) {
        entries = new LinkedHashMap<>((Map<UUID, LedgerEntry>) snapshot);
    }
}
