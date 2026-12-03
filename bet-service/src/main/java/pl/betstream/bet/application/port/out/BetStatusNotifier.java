package pl.betstream.bet.application.port.out;

import pl.betstream.bet.domain.Bet;

/**
 * Tells live clients that a bet was placed or changed status. Called only after the change is
 * committed and only for actual changes. Must return quickly and never throw: a slow or broken
 * client never affects bets.
 */
public interface BetStatusNotifier {

    void statusChanged(Bet bet);
}
