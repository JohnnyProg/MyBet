package pl.betstream.wallet.adapters.outbound.redis;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import pl.betstream.wallet.application.ServiceUnavailableException;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.application.port.out.IdempotencyStore;
import pl.betstream.wallet.config.WalletProperties;

/**
 * {@link IdempotencyStore} in Redis. Key {@code idem:wallet:{Idempotency-Key}} (bet-service uses
 * {@code idem:} on the same Redis) holds a JSON string
 * {@code {"state":"IN_PROGRESS"|"DONE","fingerprint":"…","depositId":"…","userId":"…","amount":100.00,"createdAt":"…"}},
 * readable with {@code redis-cli GET}.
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

    static final String KEY_PREFIX = "idem:wallet:";
    static final String IN_PROGRESS = "IN_PROGRESS";
    static final String DONE = "DONE";

    private static final RedisScript<Long> RELEASE =
            RedisScript.of(new ClassPathResource("redis/idem-release.lua"), Long.class);

    private static final ObjectMapper JSON = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();

    /** Stored value; the result fields only when {@code DONE}. */
    record Entry(String state, String fingerprint, UUID depositId, UUID userId, BigDecimal amount,
            Instant createdAt) {

        static Entry claim(String fingerprint) {
            return new Entry(IN_PROGRESS, fingerprint, null, null, null, null);
        }
    }

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final Duration inProgressTtl;

    public RedisIdempotencyStore(StringRedisTemplate redis, WalletProperties properties) {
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
        String claim = write(Entry.claim(fingerprint));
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
            return new Completed(
                    new DepositResult(stored.depositId(), stored.userId(), stored.amount(), stored.createdAt()));
        }
        return new InProgress();
    }

    @Override
    public void complete(String idempotencyKey, String fingerprint, DepositResult result) {
        String done = write(new Entry(DONE, fingerprint, result.depositId(), result.userId(), result.amount(),
                result.createdAt()));
        try {
            Boolean replaced = redis.opsForValue().setIfPresent(key(idempotencyKey), done, ttl);
            if (!Boolean.TRUE.equals(replaced)) {
                // The claim expired while the request ran; a retry is caught by the depositId primary key.
                log.warn("Idempotency key '{}' expired before deposit {} was stored; not remembering it",
                        idempotencyKey, result.depositId());
            }
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public void release(String idempotencyKey, String fingerprint) {
        String claim = write(Entry.claim(fingerprint));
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
