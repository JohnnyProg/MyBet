package pl.betstream.wallet.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.events.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.Topics;
import pl.betstream.wallet.application.NoReservationException;
import pl.betstream.wallet.application.port.in.SettleFunds;
import pl.betstream.wallet.application.port.in.SettleFunds.BetResult;

/**
 * Consumes {@code bet.settled} (group {@code wallet-service}) and settles each bet in its user's
 * wallet. Safe against redelivery: an event already in {@code processed_events} changes nothing, a
 * settled bet is skipped, and the ledger's unique index backs that up. Optimistic-lock conflicts are
 * retried by the {@link SettleFunds} bean itself; a bet without a reservation goes to
 * {@code bet.settled.DLT} at once.
 */
@Component
public class BetSettledListener {

    private final SettleFunds settleFunds;

    public BetSettledListener(SettleFunds settleFunds) {
        this.settleFunds = settleFunds;
    }

    /**
     * @throws EventSerializationException if the payload is not a valid {@link BetSettledEvent} (dead-lettered at once)
     * @throws NoReservationException      if the bet's stake was never reserved (dead-lettered at once)
     */
    @KafkaListener(topics = Topics.BET_SETTLED)
    public void onMessage(String payload) {
        BetSettledEvent event = EventJson.read(payload, BetSettledEvent.class);
        settleFunds.settle(event.eventId(), event.betId(), event.userId(), result(event.outcome()), event.payout());
    }

    static BetResult result(BetOutcome outcome) {
        return switch (outcome) {
            case WON -> BetResult.WON;
            case LOST -> BetResult.LOST;
        };
    }
}
