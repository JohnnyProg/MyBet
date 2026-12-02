package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.Odds;

class UpdateOddsServiceTest {

    private static final UUID MATCH = UUID.randomUUID();

    private final InMemoryOddsCache cache = new InMemoryOddsCache();
    private final UpdateOddsService service = new UpdateOddsService(cache);

    private static Odds odds(long version, String home) {
        return new Odds(MATCH, "1X2", new BigDecimal(home), new BigDecimal("3.40"), new BigDecimal("3.00"), version,
                Instant.parse("2026-12-02T12:00:00Z").plusSeconds(version));
    }

    @Test
    void firstUpdateIsCached() {
        assertThat(service.update(odds(1, "2.10"))).isTrue();

        assertThat(cache.find(MATCH)).contains(odds(1, "2.10"));
    }

    @Test
    void olderUpdateIsIgnored() {
        service.update(odds(5, "2.50"));

        assertThat(service.update(odds(3, "1.90"))).isFalse();

        assertThat(cache.find(MATCH)).contains(odds(5, "2.50"));
    }

    @Test
    void duplicateUpdateIsIgnored() {
        service.update(odds(5, "2.50"));

        assertThat(service.update(odds(5, "2.60"))).isFalse();

        assertThat(cache.find(MATCH)).contains(odds(5, "2.50"));
    }

    @Test
    void newerUpdateReplaces() {
        service.update(odds(5, "2.50"));

        assertThat(service.update(odds(6, "2.60"))).isTrue();

        assertThat(cache.find(MATCH)).contains(odds(6, "2.60"));
    }

    @Test
    void oddsOfUnknownMatchAreCached() {
        // The odds cache knows nothing about the match catalog.
        assertThat(service.update(odds(1, "2.10"))).isTrue();
    }
}
