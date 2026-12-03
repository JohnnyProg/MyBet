package pl.betstream.settlement.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static pl.betstream.settlement.application.SettlementFixture.NOW;
import static pl.betstream.settlement.application.SettlementFixture.bet;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.settlement.application.port.in.RecordAcceptedBet.Outcome;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Settlement;

class RecordAcceptedBetServiceTest {

    private static final UUID MATCH = UUID.randomUUID();

    private final SettlementFixture f = new SettlementFixture();

    @Test
    void betOfAnUnfinishedMatchIsOnlyRecorded() {
        AcceptedBet bet = bet(MATCH, "1", "50", "2.10");

        assertThat(f.recordAcceptedBet.accepted(UUID.randomUUID(), bet)).isEqualTo(Outcome.RECORDED);

        assertThat(f.acceptedBets.bets).containsOnlyKeys(bet.betId());
        assertThat(f.settlements.settlements).isEmpty();
        assertThat(f.announcements.announced).isEmpty();
        assertThat(f.matches.locks).containsEntry(MATCH, 1);
    }

    @Test
    void duplicateBetAcceptedChangesNothing() {
        AcceptedBet bet = bet(MATCH, "1", "50", "2.10");
        f.recordAcceptedBet.accepted(UUID.randomUUID(), bet);

        assertThat(f.recordAcceptedBet.accepted(UUID.randomUUID(), bet)).isEqualTo(Outcome.ALREADY_RECORDED);

        assertThat(f.acceptedBets.bets).hasSize(1);
    }

    @Test
    void betAcceptedAfterFinishedIsSettledAtOnce() {
        f.settleMatch.finished(UUID.randomUUID(), MATCH, "X");
        AcceptedBet bet = bet(MATCH, "X", "10.00", "3.40");

        assertThat(f.recordAcceptedBet.accepted(UUID.randomUUID(), bet)).isEqualTo(Outcome.RECORDED_AND_SETTLED);

        Settlement won = new Settlement(bet.betId(), bet.userId(), MATCH,
                pl.betstream.settlement.domain.Outcome.WON, new BigDecimal("34.00"), NOW);
        assertThat(f.settlements.settlements.values()).containsExactly(won);
        assertThat(f.announcements.announced).containsExactly(won);
    }

    @Test
    void lateLosingBetIsSettledLost() {
        f.settleMatch.finished(UUID.randomUUID(), MATCH, "1");
        AcceptedBet bet = bet(MATCH, "2", "10.00", "3.40");

        assertThat(f.recordAcceptedBet.accepted(UUID.randomUUID(), bet)).isEqualTo(Outcome.RECORDED_AND_SETTLED);

        assertThat(f.announcements.announced).singleElement()
                .satisfies(s -> assertThat(s.outcome()).isEqualTo(pl.betstream.settlement.domain.Outcome.LOST));
    }

    @Test
    void duplicateOfASettledLateBetChangesNothing() {
        f.settleMatch.finished(UUID.randomUUID(), MATCH, "X");
        AcceptedBet bet = bet(MATCH, "X", "10.00", "3.40");
        f.recordAcceptedBet.accepted(UUID.randomUUID(), bet);

        assertThat(f.recordAcceptedBet.accepted(UUID.randomUUID(), bet)).isEqualTo(Outcome.ALREADY_RECORDED);

        assertThat(f.announcements.announced).hasSize(1);
    }

    @Test
    void storedCopyIsSettledWhenADuplicateCarriesOtherValues() {
        AcceptedBet original = bet(MATCH, "1", "50.00", "2.10");
        f.acceptedBets.addIfMissing(original); // stored, but its settlement was rolled back earlier
        f.matches.restore(java.util.Map.of(MATCH, java.util.Optional.of("1")));
        AcceptedBet changed = new AcceptedBet(original.betId(), original.userId(), MATCH, "2",
                new BigDecimal("99"), new BigDecimal("9.99"), NOW);

        assertThat(f.recordAcceptedBet.accepted(UUID.randomUUID(), changed)).isEqualTo(Outcome.RECORDED_AND_SETTLED);

        assertThat(f.announcements.announced).singleElement()
                .satisfies(s -> assertThat(s.payout()).isEqualTo(new BigDecimal("105.00")));
    }

    @Test
    void failingAnnouncementRollsBackTheBetToo() {
        f.settleMatch.finished(UUID.randomUUID(), MATCH, "1");
        f.announcements.failing = true;
        AcceptedBet bet = bet(MATCH, "1", "50", "2.10");

        assertThatThrownBy(() -> f.recordAcceptedBet.accepted(UUID.randomUUID(), bet)).isInstanceOf(IllegalStateException.class);

        assertThat(f.acceptedBets.bets).isEmpty();
        assertThat(f.settlements.settlements).isEmpty();
    }

    // --- processed_events (Stage 6) ---

    @Test
    void sameEventTwiceIsADuplicateAndChangesNothing() {
        AcceptedBet bet = bet(MATCH, "1", "50", "2.10");
        UUID event = UUID.randomUUID();
        f.recordAcceptedBet.accepted(event, bet);

        assertThat(f.recordAcceptedBet.accepted(event, bet)).isEqualTo(Outcome.DUPLICATE_EVENT);

        assertThat(f.acceptedBets.bets).hasSize(1);
        assertThat(f.processedEvents.contains(event)).isTrue();
    }
}
