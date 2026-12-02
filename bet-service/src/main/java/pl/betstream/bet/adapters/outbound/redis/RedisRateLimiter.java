package pl.betstream.bet.adapters.outbound.redis;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.out.RateLimiter;
import pl.betstream.bet.config.BetsProperties;

/**
 * {@link RateLimiter} in Redis: a counter {@code rl:bets:{userId}:{epochSecond}} per user and
 * second, incremented by {@code redis/rate-limit.lua} in one atomic round trip, so all instances
 * share the limit.
 */
@Component
public class RedisRateLimiter implements RateLimiter {

    static final String KEY_PREFIX = "rl:bets:";

    private static final RedisScript<Long> COUNT =
            RedisScript.of(new ClassPathResource("redis/rate-limit.lua"), Long.class);

    private final StringRedisTemplate redis;
    private final int perSecond;
    private final Clock clock;

    public RedisRateLimiter(StringRedisTemplate redis, BetsProperties properties, Clock clock) {
        this.redis = redis;
        this.perSecond = properties.rateLimit().perSecond();
        this.clock = clock;
    }

    static String key(UUID userId, long epochSecond) {
        return KEY_PREFIX + userId + ":" + epochSecond;
    }

    @Override
    public boolean tryAcquire(UUID userId) {
        String key = key(userId, clock.instant().getEpochSecond());
        try {
            Long count = redis.execute(COUNT, List.of(key));
            return count != null && count <= perSecond;
        } catch (DataAccessException e) {
            throw new ServiceUnavailableException("rate limit cannot be checked: Redis is unavailable", e);
        }
    }
}
