package pl.betstream.bet.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.ServiceUnavailableException;
import pl.betstream.bet.application.UnknownBetException;
import pl.betstream.bet.application.port.in.RecordSettlement;
import pl.betstream.bet.domain.BetOutcome;
import pl.betstream.events.BetSettledEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.Topics;

/**
 * Consumes settlement-service's {@code bet.settled} and settles bets. Safe against redelivery: an
 * event already in {@code processed_events} changes no bet, a bet is settled once, and the
 * leaderboard counts each bet once. A leaderboard failure ({@link ServiceUnavailableException}) is
 * retried by {@code KafkaConsumerConfig}; the retry finds the event processed and only counts the
 * win. Events for unknown bets go to {@code bet.settled.DLT} at once.
 */
@Component
public class BetSettledListener {

    private final RecordSettlement recordSettlement;

    public BetSettledListener(RecordSettlement recordSettlement) {
        this.recordSettlement = recordSettlement;
    }

    /**
     * @throws EventSerializationException if the payload is not a valid {@link BetSettledEvent} (dead-lettered at once)
     * @throws UnknownBetException         if the bet is unknown (dead-lettered at once)
     */
    @KafkaListener(topics = Topics.BET_SETTLED)
    public void onMessage(String payload) {
        BetSettledEvent event = EventJson.read(payload, BetSettledEvent.class);
        recordSettlement.settled(event.eventId(), event.betId(), outcome(event.outcome()), event.payout());
    }

    /** The contract's outcome as bet-service's own type. */
    static BetOutcome outcome(pl.betstream.events.BetOutcome outcome) {
        return switch (outcome) {
            case WON -> BetOutcome.WON;
            case LOST -> BetOutcome.LOST;
        };
    }
}
