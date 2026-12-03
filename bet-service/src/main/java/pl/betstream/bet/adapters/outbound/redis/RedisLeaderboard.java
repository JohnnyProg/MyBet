package pl.betstream.bet.adapters.outbound.redis;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.out.Leaderboard;
import pl.betstream.bet.application.port.out.LeaderboardEntry;
import pl.betstream.bet.config.LeaderboardProperties;

/**
 * {@link Leaderboard} in a Redis sorted set (design D8). Scores are integer cents: a double holds
 * integers exactly up to 2^53, whereas summing amounts like 105.10 as doubles drifts.
 * {@code redis/leaderboard-win.lua} records the bet id and adds its payout in one atomic step, so
 * a bet is counted once however often its settlement is delivered.
 */
@Component
public class RedisLeaderboard implements Leaderboard {

    private static final Logger log = LoggerFactory.getLogger(RedisLeaderboard.class);

    private static final RedisScript<Long> WIN =
            RedisScript.of(new ClassPathResource("redis/leaderboard-win.lua"), Long.class);

    private final StringRedisTemplate redis;
    private final String key;
    private final String countedKey;

    public RedisLeaderboard(StringRedisTemplate redis, LeaderboardProperties properties) {
        this.redis = redis;
        this.key = properties.key();
        this.countedKey = properties.countedKey();
    }

    @Override
    public void recordWin(UUID betId, UUID userId, BigDecimal payout) {
        if (payout.signum() <= 0) {
            throw new IllegalArgumentException("payout of a won bet must be greater than 0 but was " + payout);
        }
        long cents = payout.movePointRight(2).longValueExact();
        try {
            Long counted = redis.execute(WIN, List.of(countedKey, key),
                    betId.toString(), Long.toString(cents), userId.toString());
            if (counted == null || counted == 0) {
                log.debug("bet {} was already counted on the leaderboard", betId);
            }
        } catch (DataAccessException e) {
            throw new ServiceUnavailableException("leaderboard cannot be updated: Redis is unavailable", e);
        }
    }

    @Override
    public List<LeaderboardEntry> top(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1 but was " + limit);
        }
        Set<TypedTuple<String>> scores;
        try {
            scores = redis.opsForZSet().reverseRangeWithScores(key, 0, limit - 1L);
        } catch (DataAccessException e) {
            throw new ServiceUnavailableException("leaderboard cannot be read: Redis is unavailable", e);
        }
        List<LeaderboardEntry> entries = new ArrayList<>();
        if (scores == null) {
            return entries;
        }
        for (TypedTuple<String> score : scores) {
            BigDecimal winnings = BigDecimal.valueOf(Math.round(score.getScore())).movePointLeft(2).setScale(2);
            entries.add(new LeaderboardEntry(entries.size() + 1, UUID.fromString(score.getValue()), winnings));
        }
        return entries;
    }
}
