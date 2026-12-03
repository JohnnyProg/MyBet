package pl.betstream.settlement.application;

import java.time.Clock;
import java.util.Objects;
import pl.betstream.settlement.application.port.out.SettlementAnnouncements;
import pl.betstream.settlement.application.port.out.Settlements;
import pl.betstream.settlement.domain.AcceptedBet;
import pl.betstream.settlement.domain.Settlement;

/** Settles one bet: stores the settlement and its announcement. Joins the caller's transaction. */
final class SettlementWriter {

    private final Settlements settlements;
    private final SettlementAnnouncements announcements;
    private final Clock clock;

    SettlementWriter(Settlements settlements, SettlementAnnouncements announcements, Clock clock) {
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
        this.announcements = Objects.requireNonNull(announcements, "announcements must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    Settlement settle(AcceptedBet bet, String result) {
        Settlement settlement = bet.settle(result, clock.instant());
        settlements.add(settlement);
        announcements.announce(settlement);
        return settlement;
    }
}
