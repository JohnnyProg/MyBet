package pl.betstream.bet.adapters.outbound.redis;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.in.PlaceBet.PlacementResult;
import pl.betstream.bet.application.port.out.IdempotencyStore;
import pl.betstream.bet.config.BetsProperties;
import pl.betstream.bet.domain.BetStatus;

/**
 * {@link IdempotencyStore} in Redis. Key {@code idem:{Idempotency-Key}} holds a JSON string
 * {@code {"state":"IN_PROGRESS"|"DONE","fingerprint":"…","betId":"…","status":"PENDING"}}, readable
 * with {@code redis-cli GET}.
 *
 * <ul>
 *   <li>claim: {@code SET NX EX <in-progress TTL>}; if the key exists, its value decides the outcome;</li>
 *   <li>complete: {@code SET XX EX <TTL>}, replacing our claim with the result;</li>
 *   <li>release: {@code redis/idem-release.lua}, deleting the key only if it still holds our claim.</li>
 * </ul>
 */
@Component
public class RedisIdempotencyStore implements IdempotencyStore {

    private static final Logger log = LoggerFactory.getLogger(RedisIdempotencyStore.class);

    static final String KEY_PREFIX = "idem:";
    static final String IN_PROGRESS = "IN_PROGRESS";
    static final String DONE = "DONE";

    private static final RedisScript<Long> RELEASE =
            RedisScript.of(new ClassPathResource("redis/idem-release.lua"), Long.class);

    private static final ObjectMapper JSON = JsonMapper.builder()
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();

    /** Stored value; {@code betId} and {@code status} only when {@code DONE}. */
    record Entry(String state, String fingerprint, UUID betId, BetStatus status) {
    }

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final Duration inProgressTtl;

    public RedisIdempotencyStore(StringRedisTemplate redis, BetsProperties properties) {
        this.redis = redis;
        this.ttl = properties.idempotency().ttl();
        this.inProgressTtl = properties.idempotency().inProgressTtl();
    }

    static String key(String idempotencyKey) {
        return KEY_PREFIX + idempotencyKey;
    }

    @Override
    public ClaimResult claim(String idempotencyKey, String fingerprint) {
        String key = key(idempotencyKey);
        String claim = write(new Entry(IN_PROGRESS, fingerprint, null, null));
        try {
            // Two attempts: the existing key may expire between SET NX and GET.
            for (int attempt = 0; attempt < 2; attempt++) {
                if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, claim, inProgressTtl))) {
                    return new Claimed();
                }
                String stored = redis.opsForValue().get(key);
                if (stored != null) {
                    return classify(read(stored), fingerprint);
                }
            }
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
        // The key keeps appearing and vanishing: another request is racing for it.
        return new InProgress();
    }

    private static ClaimResult classify(Entry stored, String fingerprint) {
        if (!fingerprint.equals(stored.fingerprint())) {
            return new Mismatch();
        }
        if (DONE.equals(stored.state())) {
            return new Completed(new PlacementResult(stored.betId(), stored.status()));
        }
        return new InProgress();
    }

    @Override
    public void complete(String idempotencyKey, String fingerprint, PlacementResult result) {
        String done = write(new Entry(DONE, fingerprint, result.betId(), result.status()));
        try {
            Boolean replaced = redis.opsForValue().setIfPresent(key(idempotencyKey), done, ttl);
            if (!Boolean.TRUE.equals(replaced)) {
                // The claim expired while the request ran; a retry is caught by the betId primary key.
                log.warn("Idempotency key '{}' expired before bet {} was stored; not remembering it",
                        idempotencyKey, result.betId());
            }
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public void release(String idempotencyKey, String fingerprint) {
        String claim = write(new Entry(IN_PROGRESS, fingerprint, null, null));
        try {
            redis.execute(RELEASE, List.of(key(idempotencyKey)), claim);
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    private static ServiceUnavailableException unavailable(DataAccessException e) {
        return new ServiceUnavailableException("idempotency key cannot be checked: Redis is unavailable", e);
    }

    private static String write(Entry entry) {
        try {
            return JSON.writeValueAsString(entry);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialize idempotency entry", e);
        }
    }

    private static Entry read(String json) {
        try {
            return JSON.readValue(json, Entry.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("unreadable idempotency entry: " + json, e);
        }
    }
}
