package pl.betstream.bet.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the winners' leaderboard, {@code betstream.leaderboard.*}.
 *
 * @param key Redis sorted set of total winnings in cents (default {@code leaderboard}); the ids of
 *            counted bets are kept in {@code <key>:counted}
 */
@ConfigurationProperties("betstream.leaderboard")
public record LeaderboardProperties(String key) {

    public LeaderboardProperties {
        key = key == null ? "leaderboard" : key;
        if (key.isBlank()) {
            throw new IllegalArgumentException("betstream.leaderboard.key must not be blank");
        }
    }

    public String countedKey() {
        return key + ":counted";
    }
}
