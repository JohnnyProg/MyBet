package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.redis.DataRedisTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import pl.betstream.bet.TestcontainersConfiguration;
import pl.betstream.bet.config.BetsProperties;

/** The fixed-window Lua counter against real Redis. */
@DataRedisTest
@Import(TestcontainersConfiguration.Redis.class)
class RedisRateLimiterIT {

    private static final int LIMIT = 5;

    @Autowired
    private StringRedisTemplate redis;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T12:00:00.100Z"));

    private RedisRateLimiter limiter() {
        return new RedisRateLimiter(redis,
                new BetsProperties(new BetsProperties.RateLimit(LIMIT), null), clock);
    }

    private long allowed(RedisRateLimiter limiter, UUID user, int requests) {
        return IntStream.range(0, requests).filter(i -> limiter.tryAcquire(user)).count();
    }

    @Test
    void limitAllowedThenRefused() {
        RedisRateLimiter limiter = limiter();
        UUID user = UUID.randomUUID();

        assertThat(allowed(limiter, user, LIMIT)).isEqualTo(LIMIT);
        assertThat(limiter.tryAcquire(user)).isFalse();
        assertThat(limiter.tryAcquire(user)).isFalse();
    }

    @Test
    void usersAreCountedSeparately() {
        RedisRateLimiter limiter = limiter();
        UUID user = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        allowed(limiter, user, LIMIT + 1);

        assertThat(limiter.tryAcquire(other)).isTrue();
    }

    @Test
    void nextSecondIsANewWindow() {
        RedisRateLimiter limiter = limiter();
        UUID user = UUID.randomUUID();
        allowed(limiter, user, LIMIT + 1);

        clock.advance(Duration.ofSeconds(1));

        assertThat(allowed(limiter, user, LIMIT)).isEqualTo(LIMIT);
        assertThat(limiter.tryAcquire(user)).isFalse();
    }

    @Test
    void windowKeyIsReadableAndExpires() {
        RedisRateLimiter limiter = limiter();
        UUID user = UUID.randomUUID();
        limiter.tryAcquire(user);
        limiter.tryAcquire(user);

        String key = "rl:bets:" + user + ":" + clock.instant().getEpochSecond();
        assertThat(redis.opsForValue().get(key)).isEqualTo("2");
        assertThat(redis.getExpire(key)).isBetween(1L, 2L);
    }
}
