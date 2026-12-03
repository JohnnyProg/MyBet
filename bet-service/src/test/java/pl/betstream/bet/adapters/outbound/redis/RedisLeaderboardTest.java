package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.config.LeaderboardProperties;

class RedisLeaderboardTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisLeaderboard leaderboard = new RedisLeaderboard(redis, new LeaderboardProperties(null));
    private final RedisConnectionFailureException failure = new RedisConnectionFailureException("connection refused");

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureOnRecordBecomesServiceUnavailable() {
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class))).thenThrow(failure);

        assertThatThrownBy(() -> leaderboard.recordWin(UUID.randomUUID(), UUID.randomUUID(), BigDecimal.TEN))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisFailureOnReadBecomesServiceUnavailable() {
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.reverseRangeWithScores(anyString(), anyLong(), anyLong())).thenThrow(failure);

        assertThatThrownBy(() -> leaderboard.top(10))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasCause(failure);
    }

    @Test
    void payoutThatIsNotAWinIsRefusedBeforeRedis() {
        assertThatThrownBy(() -> leaderboard.recordWin(UUID.randomUUID(), UUID.randomUUID(), BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> leaderboard.recordWin(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("1.005")))
                .isInstanceOf(ArithmeticException.class);
        verifyNoInteractions(redis);
    }

    @Test
    void defaultKeys() {
        LeaderboardProperties properties = new LeaderboardProperties(null);
        org.assertj.core.api.Assertions.assertThat(properties.key()).isEqualTo("leaderboard");
        org.assertj.core.api.Assertions.assertThat(properties.countedKey()).isEqualTo("leaderboard:counted");
    }
}
