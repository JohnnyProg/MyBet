package pl.betstream.wallet.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.events.BetPlacedEvent;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.Topics;
import pl.betstream.wallet.application.port.in.ReserveFunds;

/**
 * Consumes {@code bet.placed} (group {@code wallet-service}) and reserves each bet's stake. Safe
 * against redelivery: an event already in {@code processed_events} changes nothing, a bet whose stake
 * is reserved is skipped, and the ledger's unique index backs that up. Optimistic-lock conflicts are
 * retried by the {@link ReserveFunds} bean itself; anything still failing is retried with backoff and
 * then dead-lettered by {@code KafkaConsumerConfig}.
 */
@Component
public class BetPlacedListener {

    private final ReserveFunds reserveFunds;

    public BetPlacedListener(ReserveFunds reserveFunds) {
        this.reserveFunds = reserveFunds;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link BetPlacedEvent} (sent to {@code bet.placed.DLT} at once) */
    @KafkaListener(topics = Topics.BET_PLACED)
    public void onMessage(String payload) {
        BetPlacedEvent event = EventJson.read(payload, BetPlacedEvent.class);
        reserveFunds.reserve(event.eventId(), event.betId(), event.userId(), event.stake());
    }
}
