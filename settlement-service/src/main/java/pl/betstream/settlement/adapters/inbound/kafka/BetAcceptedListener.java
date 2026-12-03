package pl.betstream.settlement.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.events.BetAcceptedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.Topics;
import pl.betstream.settlement.application.port.in.RecordAcceptedBet;
import pl.betstream.settlement.domain.AcceptedBet;

/**
 * Consumes {@code bet.accepted} (group {@code settlement-service}) into the projection of accepted
 * bets. Safe against redelivery without {@code processed_events} (Stage 6): a stored bet is never
 * stored again, and a settled bet is never settled again.
 */
@Component
public class BetAcceptedListener {

    private final RecordAcceptedBet recordAcceptedBet;

    public BetAcceptedListener(RecordAcceptedBet recordAcceptedBet) {
        this.recordAcceptedBet = recordAcceptedBet;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link BetAcceptedEvent} (not retried) */
    @KafkaListener(topics = Topics.BET_ACCEPTED)
    public void onMessage(String payload) {
        recordAcceptedBet.accepted(toAcceptedBet(EventJson.read(payload, BetAcceptedEvent.class)));
    }

    /** The bet as the projection keeps it; accepted at the time bet-service accepted it. */
    static AcceptedBet toAcceptedBet(BetAcceptedEvent event) {
        return new AcceptedBet(event.betId(), event.userId(), event.matchId(), event.selection(), event.stake(),
                event.odds(), event.occurredAt());
    }
}
