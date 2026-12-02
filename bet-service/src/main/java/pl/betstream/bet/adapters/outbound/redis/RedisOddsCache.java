package pl.betstream.bet.adapters.outbound.redis;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.domain.Odds;

/**
 * {@link OddsCache} in Redis. Each match is a hash {@code odds:{matchId}} with fields
 * {@code version}, {@code market}, {@code 1}, {@code X}, {@code 2} and {@code updatedAt}, readable
 * with {@code redis-cli HGETALL}. Writes go through {@code redis/odds-cas.lua}, which Redis runs
 * atomically, so the version check and the write never interleave with another writer.
 *
 * <p>Redis failures are reported as {@link ServiceUnavailableException} (HTTP 503), like the other
 * Redis adapters: without the cache there are no current odds to serve or to check bets against.
 */
@Component
public class RedisOddsCache implements OddsCache {

    static final String KEY_PREFIX = "odds:";

    private static final RedisScript<Long> COMPARE_AND_SET =
            RedisScript.of(new ClassPathResource("redis/odds-cas.lua"), Long.class);

    private final StringRedisTemplate redis;

    public RedisOddsCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    static String key(UUID matchId) {
        return KEY_PREFIX + matchId;
    }

    @Override
    public boolean saveIfNewer(Odds odds) {
        Long written;
        try {
            written = redis.execute(COMPARE_AND_SET, List.of(key(odds.matchId())),
                    Long.toString(odds.version()),
                    odds.market(),
                    odds.home().toPlainString(),
                    odds.draw().toPlainString(),
                    odds.away().toPlainString(),
                    odds.updatedAt().toString());
        } catch (DataAccessException e) {
            throw unavailable("written", e);
        }
        return written != null && written == 1L;
    }

    @Override
    public Optional<Odds> find(UUID matchId) {
        Map<Object, Object> hash;
        try {
            hash = redis.opsForHash().entries(key(matchId));
        } catch (DataAccessException e) {
            throw unavailable("read", e);
        }
        if (hash.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Odds(matchId,
                (String) hash.get("market"),
                new BigDecimal((String) hash.get("1")),
                new BigDecimal((String) hash.get("X")),
                new BigDecimal((String) hash.get("2")),
                Long.parseLong((String) hash.get("version")),
                Instant.parse((String) hash.get("updatedAt"))));
    }

    private static ServiceUnavailableException unavailable(String operation, DataAccessException e) {
        return new ServiceUnavailableException("odds cannot be " + operation + ": Redis is unavailable", e);
    }
}
