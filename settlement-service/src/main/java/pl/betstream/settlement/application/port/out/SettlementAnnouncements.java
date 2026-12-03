package pl.betstream.settlement.application.port.out;

import pl.betstream.settlement.domain.Settlement;

/**
 * Announces settlements to downstream services ({@code bet.settled}). Joins the caller's
 * {@link Transactions transaction}, so the announcement is stored together with the settlement.
 */
public interface SettlementAnnouncements {

    void announce(Settlement settlement);
}
