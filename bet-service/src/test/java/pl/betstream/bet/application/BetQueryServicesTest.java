package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetNotFoundException;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;

class BetQueryServicesTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID OTHER_USER = UUID.randomUUID();

    private final InMemoryPlacedBets placedBets = new InMemoryPlacedBets();
    private final GetBetService getBet = new GetBetService(placedBets);
    private final ListUserBetsService listUserBets = new ListUserBetsService(placedBets);

    private Bet store(UUID user, String createdAt) {
        Bet bet = Bet.restore(UUID.randomUUID(), user, UUID.randomUUID(), MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), BetStatus.PENDING, Optional.empty(), Instant.parse(createdAt));
        placedBets.add(bet);
        return bet;
    }

    @Test
    void getReturnsStoredBet() {
        Bet bet = store(USER, "2026-12-02T12:00:00Z");

        assertThat(getBet.get(bet.id())).isSameAs(bet);
    }

    @Test
    void getUnknownBetThrowsNotFound() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> getBet.get(id))
                .isInstanceOfSatisfying(BetNotFoundException.class, e -> assertThat(e.betId()).isEqualTo(id));
    }

    @Test
    void listReturnsUsersBetsNewestFirst() {
        Bet older = store(USER, "2026-12-02T12:00:00Z");
        store(OTHER_USER, "2026-12-02T12:00:30Z");
        Bet newer = store(USER, "2026-12-02T12:01:00Z");

        assertThat(listUserBets.list(USER)).containsExactly(newer, older);
    }

    @Test
    void listOfUserWithoutBetsIsEmpty() {
        store(OTHER_USER, "2026-12-02T12:00:00Z");

        assertThat(listUserBets.list(USER)).isEmpty();
    }
}
