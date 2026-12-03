package pl.betstream.bet.application.port.out;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One line of the winners' leaderboard.
 *
 * @param rank          1-based position, highest winnings first
 * @param userId        the winner
 * @param totalWinnings sum of the payouts of the user's won bets, scale 2
 */
public record LeaderboardEntry(int rank, UUID userId, BigDecimal totalWinnings) {

    public LeaderboardEntry {
        if (rank < 1) {
            throw new IllegalArgumentException("rank must be at least 1 but was " + rank);
        }
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(totalWinnings, "totalWinnings must not be null");
    }
}
