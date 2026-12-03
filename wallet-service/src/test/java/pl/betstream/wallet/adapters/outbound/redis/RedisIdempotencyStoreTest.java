package pl.betstream.wallet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import pl.betstream.wallet.application.ServiceUnavailableException;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.config.WalletProperties;

class RedisIdempotencyStoreTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final RedisConnectionFailureException failure = new RedisConnectionFailureException("connection refused");
    private final RedisIdempotencyStore store = new RedisIdempotencyStore(redis, new WalletProperties(null, null));

    @Test
    void claimFailureBecomesServiceUnavailable() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenThrow(failure);

        assertThatThrownBy(() -> store.claim("k", "fp"))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }

    @Test
    void completeFailureBecomesServiceUnavailable() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.setIfPresent(anyString(), anyString(), any(Duration.class))).thenThrow(failure);
        DepositResult result = new DepositResult(UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN, Instant.now());

        assertThatThrownBy(() -> store.complete("k", "fp", result))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }

    @Test
    @SuppressWarnings("unchecked")
    void releaseFailureBecomesServiceUnavailable() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenThrow(failure);

        assertThatThrownBy(() -> store.release("k", "fp"))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }
}
