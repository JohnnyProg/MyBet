package pl.betstream.bet.application.port.out;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import pl.betstream.bet.application.ServiceUnavailableException;

/** Ranking of users by their total winnings from won bets (Stage 5 design D8). Derived data, not money. */
public interface Leaderboard {

    /**
     * Adds a won bet's payout to its user's total, at most once per bet however often it is called.
     *
     * @throws ServiceUnavailableException if the leaderboard store cannot be reached
     */
    void recordWin(UUID betId, UUID userId, BigDecimal payout);

    /**
     * The {@code limit} users with the highest winnings, highest first; equal winnings in a fixed order.
     *
     * @throws ServiceUnavailableException if the leaderboard store cannot be reached
     */
    List<LeaderboardEntry> top(int limit);
}
