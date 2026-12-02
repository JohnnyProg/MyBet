package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.redis.DataRedisTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import pl.betstream.bet.TestcontainersConfiguration;
import pl.betstream.bet.domain.Odds;

/** The Lua compare-and-set against real Redis. */
@DataRedisTest
@Import({TestcontainersConfiguration.Redis.class, RedisOddsCache.class})
class RedisOddsCacheIT {

    @Autowired
    private RedisOddsCache cache;

    @Autowired
    private StringRedisTemplate redis;

    private final UUID matchId = UUID.randomUUID();

    /** Prices that differ per version, so mixed-up versions would be visible. */
    private Odds odds(long version) {
        BigDecimal step = BigDecimal.valueOf(version, 2);
        return new Odds(matchId, "1X2",
                new BigDecimal("2.00").add(step), new BigDecimal("3.00").add(step), new BigDecimal("4.00").add(step),
                version, Instant.parse("2026-12-02T12:00:00.123Z").plusSeconds(version));
    }

    @Test
    void firstWriteIsStoredAsReadableHash() {
        assertThat(cache.saveIfNewer(odds(1))).isTrue();

        assertThat(cache.find(matchId)).contains(odds(1));
        assertThat(redis.opsForHash().entries("odds:" + matchId)).containsOnlyKeys(
                "version", "market", "1", "X", "2", "updatedAt");
        assertThat(redis.opsForHash().get("odds:" + matchId, "1")).isEqualTo("2.01");
        assertThat(redis.opsForHash().get("odds:" + matchId, "updatedAt")).isEqualTo("2026-12-02T12:00:01.123Z");
    }

    @Test
    void olderVersionIsIgnored() {
        cache.saveIfNewer(odds(5));

        assertThat(cache.saveIfNewer(odds(3))).isFalse();

        assertThat(cache.find(matchId)).contains(odds(5));
    }

    @Test
    void equalVersionIsIgnored() {
        cache.saveIfNewer(odds(5));
        Odds sameVersionOtherPrices = new Odds(matchId, "1X2", new BigDecimal("9.99"), new BigDecimal("9.99"),
                new BigDecimal("9.99"), 5, Instant.parse("2026-12-02T13:00:00Z"));

        assertThat(cache.saveIfNewer(sameVersionOtherPrices)).isFalse();

        assertThat(cache.find(matchId)).contains(odds(5));
    }

    @Test
    void newerVersionIsApplied() {
        cache.saveIfNewer(odds(5));

        assertThat(cache.saveIfNewer(odds(6))).isTrue();

        assertThat(cache.find(matchId)).contains(odds(6));
    }

    @Test
    void versionsAreComparedAsNumbersNotStrings() {
        cache.saveIfNewer(odds(9));

        assertThat(cache.saveIfNewer(odds(10))).isTrue();
        assertThat(cache.saveIfNewer(odds(9))).isFalse();
        assertThat(cache.find(matchId).orElseThrow().version()).isEqualTo(10);
    }

    @Test
    void findOnMissingKeyIsEmpty() {
        assertThat(cache.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void concurrentWritersInRandomOrderEndAtNewestVersion() throws Exception {
        List<Long> versions = new ArrayList<>(LongStream.rangeClosed(1, 50).boxed().toList());
        Collections.shuffle(versions);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(50);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (long version : versions) {
                results.add(pool.submit(() -> {
                    start.await();
                    return cache.saveIfNewer(odds(version));
                }));
            }
            start.countDown();
            for (Future<Boolean> result : results) {
                result.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(cache.find(matchId)).contains(odds(50));
    }
}
