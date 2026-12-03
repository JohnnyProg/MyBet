package pl.betstream.bet.application.port.in;

import java.util.List;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.port.out.LeaderboardEntry;

/** Reads the top of the winners' leaderboard, from Redis only. */
public interface GetLeaderboard {

    /**
     * @param limit how many users, at least 1
     * @throws ServiceUnavailableException if the leaderboard cannot be read
     */
    List<LeaderboardEntry> top(int limit);
}
