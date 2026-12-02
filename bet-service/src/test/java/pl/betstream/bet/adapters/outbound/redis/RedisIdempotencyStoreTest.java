package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.config.BetsProperties;

class RedisIdempotencyStoreTest {

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureBecomesServiceUnavailable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        RedisConnectionFailureException failure = new RedisConnectionFailureException("connection refused");
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(failure);
        RedisIdempotencyStore store = new RedisIdempotencyStore(redis, new BetsProperties(null, null));

        assertThatThrownBy(() -> store.claim("k", "fp"))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }
}
