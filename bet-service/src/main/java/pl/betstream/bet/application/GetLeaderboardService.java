package pl.betstream.bet.application;

import java.util.List;
import java.util.Objects;
import pl.betstream.bet.application.port.in.GetLeaderboard;
import pl.betstream.bet.application.port.out.Leaderboard;
import pl.betstream.bet.application.port.out.LeaderboardEntry;

/** Serves the leaderboard from its store only, never from the database. */
public class GetLeaderboardService implements GetLeaderboard {

    private final Leaderboard leaderboard;

    public GetLeaderboardService(Leaderboard leaderboard) {
        this.leaderboard = Objects.requireNonNull(leaderboard, "leaderboard must not be null");
    }

    @Override
    public List<LeaderboardEntry> top(int limit) {
        return leaderboard.top(limit);
    }
}
