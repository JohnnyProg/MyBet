package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.config.BetsProperties;

class RedisRateLimiterTest {

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureBecomesServiceUnavailable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisConnectionFailureException failure = new RedisConnectionFailureException("connection refused");
        when(redis.execute(any(RedisScript.class), anyList())).thenThrow(failure);
        RedisRateLimiter limiter = new RedisRateLimiter(redis, new BetsProperties(null, null), Clock.systemUTC());

        assertThatThrownBy(() -> limiter.tryAcquire(UUID.randomUUID()))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }
}
