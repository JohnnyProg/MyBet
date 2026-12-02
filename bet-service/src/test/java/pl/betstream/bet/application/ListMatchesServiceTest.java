package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;

class ListMatchesServiceTest {

    private final InMemoryMatchRepository repository = new InMemoryMatchRepository();
    private final ListMatchesService service = new ListMatchesService(repository);

    private static Match match(String id, String kickoff) {
        return Match.from(new MatchSnapshot(UUID.fromString(id), "A", "B", Instant.parse(kickoff),
                MatchStatus.CREATED, null));
    }

    @Test
    void emptyCatalog() {
        assertThat(service.list()).isEmpty();
    }

    @Test
    void orderedByKickoffThenId() {
        repository.save(match("00000000-0000-0000-0000-000000000003", "2026-12-02T16:00:00Z"));
        repository.save(match("00000000-0000-0000-0000-000000000002", "2026-12-02T15:00:00Z"));
        repository.save(match("00000000-0000-0000-0000-000000000001", "2026-12-02T15:00:00Z"));

        assertThat(service.list()).extracting(m -> m.id().toString()).containsExactly(
                "00000000-0000-0000-0000-000000000001",
                "00000000-0000-0000-0000-000000000002",
                "00000000-0000-0000-0000-000000000003");
    }
}
