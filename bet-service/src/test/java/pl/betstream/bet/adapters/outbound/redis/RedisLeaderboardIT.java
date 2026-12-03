package pl.betstream.bet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.redis.DataRedisTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import pl.betstream.bet.TestcontainersConfiguration;
import pl.betstream.bet.application.port.out.LeaderboardEntry;
import pl.betstream.bet.config.LeaderboardProperties;

/** The leaderboard's Lua script and sorted set against real Redis. */
@DataRedisTest
@Import(TestcontainersConfiguration.Redis.class)
class RedisLeaderboardIT {

    private static final String KEY = "test-leaderboard";

    @Autowired
    private StringRedisTemplate redis;

    private RedisLeaderboard leaderboard;

    @BeforeEach
    void emptyBoard() {
        redis.delete(java.util.List.of(KEY, KEY + ":counted"));
        leaderboard = new RedisLeaderboard(redis, new LeaderboardProperties(KEY));
    }

    private static LeaderboardEntry entry(int rank, UUID user, String winnings) {
        return new LeaderboardEntry(rank, user, new BigDecimal(winnings));
    }

    @Test
    void emptyBoardHasNoEntries() {
        assertThat(leaderboard.top(10)).isEmpty();
    }

    @Test
    void winsAddUpExactlyToTheCent() {
        UUID user = UUID.randomUUID();

        leaderboard.recordWin(UUID.randomUUID(), user, new BigDecimal("105.00"));
        leaderboard.recordWin(UUID.randomUUID(), user, new BigDecimal("0.10"));

        assertThat(leaderboard.top(10)).containsExactly(entry(1, user, "105.10"));
        assertThat(redis.opsForZSet().score(KEY, user.toString())).isEqualTo(10510.0);
    }

    @Test
    void manySmallWinsDoNotDrift() {
        UUID user = UUID.randomUUID();
        for (int i = 0; i < 100; i++) {
            leaderboard.recordWin(UUID.randomUUID(), user, new BigDecimal("0.10"));
        }

        assertThat(leaderboard.top(1).getFirst().totalWinnings()).isEqualTo(new BigDecimal("10.00"));
    }

    @Test
    void aBetIsCountedOnce() {
        UUID user = UUID.randomUUID();
        UUID bet = UUID.randomUUID();

        leaderboard.recordWin(bet, user, new BigDecimal("105.00"));
        leaderboard.recordWin(bet, user, new BigDecimal("105.00"));

        assertThat(leaderboard.top(10)).containsExactly(entry(1, user, "105.00"));
        assertThat(redis.opsForSet().isMember(KEY + ":counted", bet.toString())).isTrue();
    }

    @Test
    void highestWinningsFirstAndLimited() {
        UUID u = UUID.randomUUID();
        UUID v = UUID.randomUUID();
        UUID w = UUID.randomUUID();
        leaderboard.recordWin(UUID.randomUUID(), u, new BigDecimal("105.00"));
        leaderboard.recordWin(UUID.randomUUID(), v, new BigDecimal("300.00"));
        leaderboard.recordWin(UUID.randomUUID(), w, new BigDecimal("50.00"));

        assertThat(leaderboard.top(2)).containsExactly(entry(1, v, "300.00"), entry(2, u, "105.00"));
        assertThat(leaderboard.top(100)).extracting(LeaderboardEntry::userId).containsExactly(v, u, w);
    }

    @Test
    void equalWinningsAreOrderedByUserIdDescending() {
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("ffffffff-0000-0000-0000-000000000001");
        leaderboard.recordWin(UUID.randomUUID(), low, new BigDecimal("10.00"));
        leaderboard.recordWin(UUID.randomUUID(), high, new BigDecimal("10.00"));

        for (int i = 0; i < 3; i++) {
            assertThat(leaderboard.top(10)).containsExactly(entry(1, high, "10.00"), entry(2, low, "10.00"));
        }
    }
}
