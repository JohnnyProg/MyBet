package pl.betstream.bet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class BetTest {

    private static final UUID BET_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");

    private static Match match(MatchStatus status) {
        return Match.restore(MATCH_ID, "Lions", "Tigers", Instant.parse("2026-12-02T15:00:00Z"), status,
                status == MatchStatus.FINISHED ? MatchResult.HOME_WIN : null);
    }

    private static Odds odds(String home, String draw, String away) {
        return new Odds(MATCH_ID, "1X2", new BigDecimal(home), new BigDecimal(draw), new BigDecimal(away), 18, NOW);
    }

    private static final Odds CURRENT = odds("2.30", "3.40", "3.00");

    private static Bet place(MatchStatus status, MatchResult selection, String stake, String expected,
            Optional<Odds> odds) {
        return Bet.place(BET_ID, USER_ID, match(status), selection, new BigDecimal(stake), new BigDecimal(expected),
                odds, NOW);
    }

    @ParameterizedTest
    @EnumSource(value = MatchStatus.class, names = {"CREATED", "STARTED"})
    void openMatchAcceptsBet(MatchStatus status) {
        Bet bet = place(status, MatchResult.HOME_WIN, "50", "2.30", Optional.of(CURRENT));

        assertThat(bet.id()).isEqualTo(BET_ID);
        assertThat(bet.userId()).isEqualTo(USER_ID);
        assertThat(bet.matchId()).isEqualTo(MATCH_ID);
        assertThat(bet.selection()).isEqualTo(MatchResult.HOME_WIN);
        assertThat(bet.stake()).isEqualTo(new BigDecimal("50.00"));
        assertThat(bet.odds()).isEqualTo(new BigDecimal("2.30"));
        assertThat(bet.status()).isEqualTo(BetStatus.PENDING);
        assertThat(bet.createdAt()).isEqualTo(NOW);
    }

    @Test
    void finishedMatchRefusesBet() {
        assertThatThrownBy(() -> place(MatchStatus.FINISHED, MatchResult.HOME_WIN, "50", "2.30",
                Optional.of(CURRENT)))
                .isInstanceOfSatisfying(MatchClosedException.class, e -> assertThat(e.matchId()).isEqualTo(MATCH_ID));
    }

    @Test
    void oddsMismatchCarriesCurrentOdds() {
        assertThatThrownBy(() -> place(MatchStatus.STARTED, MatchResult.HOME_WIN, "50", "2.10",
                Optional.of(CURRENT)))
                .isInstanceOfSatisfying(OddsChangedException.class, e -> {
                    assertThat(e.matchId()).isEqualTo(MATCH_ID);
                    assertThat(e.currentOdds()).contains(CURRENT);
                });
    }

    @Test
    void mismatchIsCheckedForTheChosenSelection() {
        assertThatThrownBy(() -> place(MatchStatus.STARTED, MatchResult.DRAW, "50", "2.30", Optional.of(CURRENT)))
                .isInstanceOf(OddsChangedException.class);
        assertThat(place(MatchStatus.STARTED, MatchResult.AWAY_WIN, "50", "3.00", Optional.of(CURRENT)).odds())
                .isEqualTo(new BigDecimal("3.00"));
    }

    @Test
    void noOddsRefusesBetWithoutOdds() {
        assertThatThrownBy(() -> place(MatchStatus.CREATED, MatchResult.HOME_WIN, "50", "2.30", Optional.empty()))
                .isInstanceOfSatisfying(OddsChangedException.class, e -> assertThat(e.currentOdds()).isEmpty());
    }

    @Test
    void equalOddsWrittenDifferentlyAreAccepted() {
        Bet bet = place(MatchStatus.STARTED, MatchResult.HOME_WIN, "50", "2.1",
                Optional.of(odds("2.10", "3.40", "3.00")));

        assertThat(bet.odds()).isEqualTo(new BigDecimal("2.10"));
    }

    @Test
    void betTakesTheCachedPrice() {
        Bet bet = place(MatchStatus.STARTED, MatchResult.HOME_WIN, "50", "2.100",
                Optional.of(odds("2.10", "3.40", "3.00")));

        assertThat(bet.odds()).isEqualTo(new BigDecimal("2.10"));
        assertThat(bet.odds().scale()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1"})
    void nonPositiveStakeIsRejected(String stake) {
        assertThatThrownBy(() -> place(MatchStatus.STARTED, MatchResult.HOME_WIN, stake, "2.30",
                Optional.of(CURRENT)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("stake");
    }

    @Test
    void stakeWithThreeDecimalsIsRejected() {
        assertThatThrownBy(() -> place(MatchStatus.STARTED, MatchResult.HOME_WIN, "10.005", "2.30",
                Optional.of(CURRENT)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("10.005");
    }

    @Test
    void invalidStakeIsRejectedBeforeMatchAndOddsChecks() {
        assertThatThrownBy(() -> place(MatchStatus.FINISHED, MatchResult.HOME_WIN, "0", "2.30", Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void oddsOfAnotherMatchAreRejected() {
        Odds other = new Odds(UUID.randomUUID(), "1X2", new BigDecimal("2.30"), new BigDecimal("3.40"),
                new BigDecimal("3.00"), 1, NOW);

        assertThatThrownBy(() -> place(MatchStatus.STARTED, MatchResult.HOME_WIN, "50", "2.30", Optional.of(other)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void restoreKeepsValuesAtScaleTwo() {
        Bet bet = Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.DRAW, new BigDecimal("12.5"),
                new BigDecimal("3.4"), BetStatus.PENDING, Optional.empty(), NOW);

        assertThat(bet.stake()).isEqualTo(new BigDecimal("12.50"));
        assertThat(bet.odds()).isEqualTo(new BigDecimal("3.40"));
        assertThat(bet.selection()).isEqualTo(MatchResult.DRAW);
    }

    @Test
    void restoreRejectsInvalidValues() {
        assertThatThrownBy(() -> Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.DRAW, BigDecimal.ZERO,
                new BigDecimal("3.40"), BetStatus.PENDING, Optional.empty(), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.DRAW, BigDecimal.TEN,
                new BigDecimal("1.00"), BetStatus.PENDING, Optional.empty(), NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Bet.restore(BET_ID, null, MATCH_ID, MatchResult.DRAW, BigDecimal.TEN,
                new BigDecimal("3.40"), BetStatus.PENDING, Optional.empty(), NOW))
                .isInstanceOf(NullPointerException.class)
                .hasMessageStartingWith("userId");
    }

    // --- Decisions ---

    private static Bet stored(BetStatus status, Optional<RejectionReason> reason) {
        return Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), status, reason, NOW);
    }

    private static Bet pending() {
        return stored(BetStatus.PENDING, Optional.empty());
    }

    @Test
    void pendingBetIsAccepted() {
        Bet pending = pending();

        Bet accepted = pending.accept();

        assertThat(accepted).isNotSameAs(pending);
        assertThat(accepted.status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(accepted.rejectionReason()).isEmpty();
        assertThat(accepted).usingRecursiveComparison().ignoringFields("status").isEqualTo(pending);
        assertThat(pending.status()).as("the original is unchanged").isEqualTo(BetStatus.PENDING);
    }

    @ParameterizedTest
    @EnumSource(RejectionReason.class)
    void pendingBetIsRejectedWithItsReason(RejectionReason reason) {
        Bet rejected = pending().reject(reason);

        assertThat(rejected.status()).isEqualTo(BetStatus.REJECTED);
        assertThat(rejected.rejectionReason()).contains(reason);
        assertThat(rejected.stake()).isEqualTo(new BigDecimal("50.00"));
    }

    @Test
    void repeatedAcceptReturnsTheSameInstance() {
        Bet accepted = pending().accept();

        assertThat(accepted.accept()).isSameAs(accepted);
    }

    @Test
    void repeatedRejectReturnsTheSameInstanceKeepingTheFirstReason() {
        Bet rejected = pending().reject(RejectionReason.INSUFFICIENT_FUNDS);

        assertThat(rejected.reject(RejectionReason.INSUFFICIENT_FUNDS)).isSameAs(rejected);
        assertThat(rejected.reject(RejectionReason.WALLET_NOT_FOUND)).isSameAs(rejected);
    }

    @Test
    void acceptingARejectedBetIsRefused() {
        Bet rejected = pending().reject(RejectionReason.INSUFFICIENT_FUNDS);

        assertThatThrownBy(rejected::accept)
                .isInstanceOfSatisfying(BetAlreadyDecidedException.class, e -> {
                    assertThat(e.betId()).isEqualTo(BET_ID);
                    assertThat(e.current()).isEqualTo(BetStatus.REJECTED);
                    assertThat(e.requested()).isEqualTo(BetStatus.ACCEPTED);
                })
                .hasMessageContaining(BET_ID.toString());
    }

    @Test
    void rejectingAnAcceptedBetIsRefused() {
        Bet accepted = pending().accept();

        assertThatThrownBy(() -> accepted.reject(RejectionReason.INSUFFICIENT_FUNDS))
                .isInstanceOfSatisfying(BetAlreadyDecidedException.class, e -> {
                    assertThat(e.current()).isEqualTo(BetStatus.ACCEPTED);
                    assertThat(e.requested()).isEqualTo(BetStatus.REJECTED);
                });
    }

    @Test
    void rejectRequiresAReason() {
        assertThatThrownBy(() -> pending().reject(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void restoreKeepsTheReasonOfARejectedBet() {
        Bet rejected = stored(BetStatus.REJECTED, Optional.of(RejectionReason.WALLET_NOT_FOUND));

        assertThat(rejected.rejectionReason()).contains(RejectionReason.WALLET_NOT_FOUND);
    }

    @Test
    void restoreRequiresAReasonExactlyForRejectedBets() {
        assertThatThrownBy(() -> stored(BetStatus.REJECTED, Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("rejectionReason");
        assertThatThrownBy(() -> stored(BetStatus.ACCEPTED, Optional.of(RejectionReason.INSUFFICIENT_FUNDS)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("rejectionReason");
        assertThatThrownBy(() -> stored(BetStatus.PENDING, Optional.of(RejectionReason.INSUFFICIENT_FUNDS)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageStartingWith("rejectionReason");
        assertThatThrownBy(() -> stored(BetStatus.PENDING, null)).isInstanceOf(NullPointerException.class);
    }

    // --- Settlement ---

    private static Bet settled(BetStatus status, String payout) {
        return Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), status, Optional.empty(), Optional.of(new BigDecimal(payout)), NOW);
    }

    private static Bet accepted() {
        return stored(BetStatus.ACCEPTED, Optional.empty());
    }

    @Test
    void acceptedBetIsWonWithItsPayout() {
        Bet accepted = accepted();

        Bet won = accepted.settle(BetOutcome.WON, new BigDecimal("105"));

        assertThat(won).isNotSameAs(accepted);
        assertThat(won.status()).isEqualTo(BetStatus.WON);
        assertThat(won.payout()).contains(new BigDecimal("105.00"));
        assertThat(won.rejectionReason()).isEmpty();
        assertThat(won.id()).isEqualTo(BET_ID);
        assertThat(won.stake()).isEqualTo(new BigDecimal("50.00"));
        assertThat(won.createdAt()).isEqualTo(NOW);
        assertThat(accepted.status()).isEqualTo(BetStatus.ACCEPTED);
        assertThat(accepted.payout()).isEmpty();
    }

    @Test
    void acceptedBetIsLostWithZeroPayout() {
        Bet lost = accepted().settle(BetOutcome.LOST, BigDecimal.ZERO);

        assertThat(lost.status()).isEqualTo(BetStatus.LOST);
        assertThat(lost.payout()).contains(new BigDecimal("0.00"));
    }

    @Test
    void repeatedSettlementReturnsTheSameInstance() {
        Bet won = accepted().settle(BetOutcome.WON, new BigDecimal("105.00"));
        Bet lost = accepted().settle(BetOutcome.LOST, BigDecimal.ZERO);

        assertThat(won.settle(BetOutcome.WON, new BigDecimal("105"))).isSameAs(won);
        assertThat(lost.settle(BetOutcome.LOST, new BigDecimal("0.00"))).isSameAs(lost);
    }

    @Test
    void contradictingSettlementIsRefused() {
        Bet won = settled(BetStatus.WON, "105.00");
        Bet lost = settled(BetStatus.LOST, "0");

        assertThatThrownBy(() -> won.settle(BetOutcome.LOST, BigDecimal.ZERO))
                .isInstanceOf(BetAlreadyDecidedException.class)
                .hasMessage("bet " + BET_ID + " is already WON and cannot become LOST");
        assertThatThrownBy(() -> won.settle(BetOutcome.WON, new BigDecimal("106.00")))
                .isInstanceOf(BetAlreadyDecidedException.class);
        assertThatThrownBy(() -> lost.settle(BetOutcome.WON, BigDecimal.TEN))
                .isInstanceOf(BetAlreadyDecidedException.class);
    }

    @Test
    void onlyAcceptedBetsCanBeSettled() {
        assertThatThrownBy(() -> pending().settle(BetOutcome.WON, BigDecimal.TEN))
                .isInstanceOf(BetAlreadyDecidedException.class)
                .hasMessage("bet " + BET_ID + " is already PENDING and cannot become WON");
        assertThatThrownBy(() -> stored(BetStatus.REJECTED, Optional.of(RejectionReason.INSUFFICIENT_FUNDS))
                .settle(BetOutcome.LOST, BigDecimal.ZERO))
                .isInstanceOf(BetAlreadyDecidedException.class);
    }

    @Test
    void payoutMustFitTheOutcome() {
        assertThatThrownBy(() -> accepted().settle(BetOutcome.WON, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout must be greater than 0 for a WON bet");
        assertThatThrownBy(() -> accepted().settle(BetOutcome.LOST, BigDecimal.TEN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout must be 0 for a LOST bet");
        assertThatThrownBy(() -> accepted().settle(BetOutcome.WON, new BigDecimal("1.005")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout must have at most 2 decimal places");
        assertThatThrownBy(() -> accepted().settle(BetOutcome.WON, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void settledBetsIgnoreALateFundsReservedButRefuseARejection() {
        Bet won = settled(BetStatus.WON, "105");

        assertThat(won.accept()).isSameAs(won);
        assertThatThrownBy(() -> won.reject(RejectionReason.INSUFFICIENT_FUNDS))
                .isInstanceOf(BetAlreadyDecidedException.class);
    }

    @Test
    void restoreRequiresAPayoutExactlyForSettledBets() {
        assertThat(settled(BetStatus.WON, "105").payout()).contains(new BigDecimal("105.00"));
        assertThatThrownBy(() -> Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.HOME_WIN, BigDecimal.TEN,
                new BigDecimal("2.10"), BetStatus.WON, Optional.empty(), Optional.empty(), NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout must be present exactly for WON and LOST bets");
        assertThatThrownBy(() -> Bet.restore(BET_ID, USER_ID, MATCH_ID, MatchResult.HOME_WIN, BigDecimal.TEN,
                new BigDecimal("2.10"), BetStatus.ACCEPTED, Optional.empty(), Optional.of(BigDecimal.TEN), NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout must be present exactly for WON and LOST bets");
        assertThatThrownBy(() -> settled(BetStatus.LOST, "5"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("payout must be 0 for a LOST bet");
    }
}
