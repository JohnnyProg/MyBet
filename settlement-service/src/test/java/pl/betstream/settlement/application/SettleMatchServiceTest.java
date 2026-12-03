package pl.betstream.settlement.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static pl.betstream.settlement.application.SettlementFixture.NOW;
import static pl.betstream.settlement.application.SettlementFixture.bet;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.settlement.application.port.in.SettleMatch.Result;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Outcome;
import pl.betstream.settlement.domain.Settlement;

class SettleMatchServiceTest {

    private static final UUID MATCH = UUID.randomUUID();

    private final SettlementFixture f = new SettlementFixture();

    @Test
    void winnersAndLosersAreSettledAndAnnouncedInOneTransaction() {
        AcceptedBet a = bet(MATCH, "1", "50.00", "2.10");
        AcceptedBet b = bet(MATCH, "2", "20.00", "3.00");
        f.acceptedBets.addIfMissing(a);
        f.acceptedBets.addIfMissing(b);

        assertThat(f.settleMatch.finished(UUID.randomUUID(), MATCH, "1")).isEqualTo(new Result(2, false));

        Settlement won = new Settlement(a.betId(), a.userId(), MATCH, Outcome.WON, new BigDecimal("105.00"), NOW);
        Settlement lost = new Settlement(b.betId(), b.userId(), MATCH, Outcome.LOST, BigDecimal.ZERO, NOW);
        assertThat(f.settlements.settlements.values()).containsExactlyInAnyOrder(won, lost);
        assertThat(f.announcements.announced).containsExactlyInAnyOrder(won, lost);
        assertThat(f.matches.result(MATCH)).contains("1");
        assertThat(f.matches.locks).containsEntry(MATCH, 1);
        assertThat(f.transactions.committed).isEqualTo(1);
    }

    @Test
    void otherMatchesBetsAreNotSettled() {
        AcceptedBet other = bet(UUID.randomUUID(), "1", "10", "2");
        f.acceptedBets.addIfMissing(other);

        assertThat(f.settleMatch.finished(UUID.randomUUID(), MATCH, "1")).isEqualTo(new Result(0, false));

        assertThat(f.settlements.settlements).isEmpty();
    }

    @Test
    void matchWithoutBetsStoresTheResultButSettlesNothing() {
        assertThat(f.settleMatch.finished(UUID.randomUUID(), MATCH, "X")).isEqualTo(new Result(0, false));

        assertThat(f.settlements.settlements).isEmpty();
        assertThat(f.announcements.announced).isEmpty();
        assertThat(f.matches.result(MATCH)).contains("X");
    }

    @Test
    void duplicateFinishedEventSettlesNothingAgain() {
        f.acceptedBets.addIfMissing(bet(MATCH, "1", "50", "2.10"));
        f.settleMatch.finished(UUID.randomUUID(), MATCH, "1");

        assertThat(f.settleMatch.finished(UUID.randomUUID(), MATCH, "1")).isEqualTo(new Result(0, false));

        assertThat(f.settlements.settlements).hasSize(1);
        assertThat(f.announcements.announced).hasSize(1);
    }

    @Test
    void conflictingSecondResultIsIgnored() {
        AcceptedBet a = bet(MATCH, "1", "50", "2.10");
        f.acceptedBets.addIfMissing(a);
        f.settleMatch.finished(UUID.randomUUID(), MATCH, "1");
        AcceptedBet late = bet(MATCH, "2", "10", "2");
        f.acceptedBets.addIfMissing(late); // e.g. stored without the service, so not settled yet

        assertThat(f.settleMatch.finished(UUID.randomUUID(), MATCH, "2")).isEqualTo(new Result(0, true));

        assertThat(f.matches.result(MATCH)).contains("1");
        assertThat(f.settlements.settlements).containsOnlyKeys(a.betId());
        assertThat(f.settlements.settlements.get(a.betId()).outcome()).isEqualTo(Outcome.WON);
    }

    @Test
    void failingAnnouncementRollsBackTheWholeMatch() {
        f.acceptedBets.addIfMissing(bet(MATCH, "1", "50", "2.10"));
        f.acceptedBets.addIfMissing(bet(MATCH, "2", "50", "2.10"));
        f.announcements.failing = true;

        assertThatThrownBy(() -> f.settleMatch.finished(UUID.randomUUID(), MATCH, "1")).isInstanceOf(IllegalStateException.class);

        assertThat(f.settlements.settlements).isEmpty();
        assertThat(f.matches.result(MATCH)).isEmpty();
        assertThat(f.transactions.rolledBack).isEqualTo(1);

        // Processed again later: everything is settled.
        f.announcements.failing = false;
        assertThat(f.settleMatch.finished(UUID.randomUUID(), MATCH, "1")).isEqualTo(new Result(2, false));
        assertThat(f.announcements.announced).hasSize(2);
    }

    @Test
    void invalidResultIsRejectedBeforeAnything() {
        assertThatThrownBy(() -> f.settleMatch.finished(UUID.randomUUID(), MATCH, "3"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("result must be one of");
        assertThat(f.matches.locks).isEmpty();
    }

    // --- processed_events (Stage 6) ---

    @Test
    void sameFinishedEventTwiceSettlesOnce() {
        f.acceptedBets.addIfMissing(bet(MATCH, "1", "50.00", "2.10"));
        UUID event = UUID.randomUUID();
        f.settleMatch.finished(event, MATCH, "1");
        f.acceptedBets.addIfMissing(bet(MATCH, "1", "10.00", "2.10"));

        assertThat(f.settleMatch.finished(event, MATCH, "1")).isEqualTo(Result.duplicate());

        assertThat(f.settlements.settlements).hasSize(1);
        assertThat(f.announcements.announced).hasSize(1);
        assertThat(f.processedEvents.size()).isEqualTo(1);
    }
}
