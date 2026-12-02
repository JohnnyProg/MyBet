package pl.betstream.bet.application;

import java.util.List;
import java.util.Objects;
import pl.betstream.bet.application.port.in.ListMatches;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.domain.Match;

public class ListMatchesService implements ListMatches {

    private final MatchRepository matches;

    public ListMatchesService(MatchRepository matches) {
        this.matches = Objects.requireNonNull(matches, "matches must not be null");
    }

    @Override
    public List<Match> list() {
        return matches.findAllOrderedByKickoff();
    }
}
