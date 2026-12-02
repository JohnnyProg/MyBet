package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.domain.Odds;

class RedisOddsCacheTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisOddsCache cache = new RedisOddsCache(redis);
    private final RedisConnectionFailureException failure = new RedisConnectionFailureException("connection refused");

    @Test
    @SuppressWarnings("unchecked")
    void readFailureBecomesServiceUnavailable() {
        HashOperations<String, Object, Object> hashes = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashes);
        when(hashes.entries(anyString())).thenThrow(failure);

        assertThatThrownBy(() -> cache.find(UUID.randomUUID()))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage("odds cannot be read: Redis is unavailable")
                .hasCause(failure);
    }

    @Test
    @SuppressWarnings("unchecked")
    void writeFailureBecomesServiceUnavailable() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenThrow(failure);
        Odds odds = new Odds(UUID.randomUUID(), "1X2", new BigDecimal("2.10"), new BigDecimal("3.40"),
                new BigDecimal("3.00"), 1, Instant.parse("2026-12-02T12:00:00Z"));

        assertThatThrownBy(() -> cache.saveIfNewer(odds))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }
}
