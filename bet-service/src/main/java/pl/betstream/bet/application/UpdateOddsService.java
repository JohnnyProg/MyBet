package pl.betstream.bet.application;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.UpdateOdds;
import java.util.UUID;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.application.port.out.ProcessedEvents;
import pl.betstream.bet.application.port.out.Transactions;
import pl.betstream.bet.domain.Odds;

/**
 * Caches odds updates; stale and duplicate versions are ignored by the cache's compare-and-set. The
 * event is recorded in {@code processed_events} (Stage 6) in a transaction around the cache write: if
 * Redis fails the record is rolled back, so the event is retried; if the commit fails after the write,
 * the redelivered event repeats a compare-and-set that changes nothing.
 */
public class UpdateOddsService implements UpdateOdds {

    private static final Logger log = LoggerFactory.getLogger(UpdateOddsService.class);

    private final OddsCache cache;
    private final ProcessedEvents processedEvents;
    private final Transactions transactions;

    public UpdateOddsService(OddsCache cache, ProcessedEvents processedEvents, Transactions transactions) {
        this.cache = Objects.requireNonNull(cache, "cache must not be null");
        this.processedEvents = Objects.requireNonNull(processedEvents, "processedEvents must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    @Override
    public boolean update(UUID eventId, Odds odds) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(odds, "odds must not be null");
        return transactions.inTransaction(() -> {
            if (!processedEvents.markProcessed(eventId)) {
                log.debug("Ignored odds event {} for match {}: already processed", eventId, odds.matchId());
                return false;
            }
            return cacheIfNewer(odds);
        });
    }

    private boolean cacheIfNewer(Odds odds) {
        boolean stored = cache.saveIfNewer(odds);
        if (!stored) {
            log.debug("Ignored odds v{} for match {}: cached version is equal or newer", odds.version(),
                    odds.matchId());
        }
        return stored;
    }
}
