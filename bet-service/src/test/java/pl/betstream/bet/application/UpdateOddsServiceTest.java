package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.Odds;

class UpdateOddsServiceTest {

    private static final UUID MATCH = UUID.randomUUID();

    private final InMemoryOddsCache cache = new InMemoryOddsCache();
    private final InMemoryProcessedEvents processedEvents = new InMemoryProcessedEvents();
    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final UpdateOddsService service = new UpdateOddsService(cache, processedEvents, transactions);

    private static Odds odds(long version, String home) {
        return new Odds(MATCH, "1X2", new BigDecimal(home), new BigDecimal("3.40"), new BigDecimal("3.00"), version,
                Instant.parse("2026-12-02T12:00:00Z").plusSeconds(version));
    }

    @Test
    void firstUpdateIsCached() {
        assertThat(service.update(UUID.randomUUID(), odds(1, "2.10"))).isTrue();

        assertThat(cache.find(MATCH)).contains(odds(1, "2.10"));
    }

    @Test
    void olderUpdateIsIgnored() {
        service.update(UUID.randomUUID(), odds(5, "2.50"));

        assertThat(service.update(UUID.randomUUID(), odds(3, "1.90"))).isFalse();

        assertThat(cache.find(MATCH)).contains(odds(5, "2.50"));
    }

    @Test
    void duplicateUpdateIsIgnored() {
        service.update(UUID.randomUUID(), odds(5, "2.50"));

        assertThat(service.update(UUID.randomUUID(), odds(5, "2.60"))).isFalse();

        assertThat(cache.find(MATCH)).contains(odds(5, "2.50"));
    }

    @Test
    void newerUpdateReplaces() {
        service.update(UUID.randomUUID(), odds(5, "2.50"));

        assertThat(service.update(UUID.randomUUID(), odds(6, "2.60"))).isTrue();

        assertThat(cache.find(MATCH)).contains(odds(6, "2.60"));
    }

    @Test
    void oddsOfUnknownMatchAreCached() {
        // The odds cache knows nothing about the match catalog.
        assertThat(service.update(UUID.randomUUID(), odds(1, "2.10"))).isTrue();
    }

    // --- processed_events (Stage 6) ---

    @Test
    void sameEventIdIsAppliedOnce() {
        UUID event = UUID.randomUUID();
        service.update(event, odds(1, "2.10"));

        assertThat(service.update(event, odds(2, "2.50"))).isFalse();

        assertThat(cache.find(MATCH)).contains(odds(1, "2.10"));
    }

    @Test
    void failedCacheWriteLeavesTheEventUnrecordedForARetry() {
        transactions.register(processedEvents);
        UpdateOddsService failing = new UpdateOddsService(new pl.betstream.bet.application.port.out.OddsCache() {
            @Override
            public boolean saveIfNewer(Odds odds) {
                throw new ServiceUnavailableException("Redis down", null);
            }

            @Override
            public java.util.Optional<Odds> find(UUID matchId) {
                return java.util.Optional.empty();
            }
        }, processedEvents, transactions);
        UUID event = UUID.randomUUID();

        assertThatThrownBy(() -> failing.update(event, odds(1, "2.10")))
                .isInstanceOf(ServiceUnavailableException.class);

        assertThat(processedEvents.contains(event)).isFalse();
        assertThat(service.update(event, odds(1, "2.10"))).isTrue();
    }
}
