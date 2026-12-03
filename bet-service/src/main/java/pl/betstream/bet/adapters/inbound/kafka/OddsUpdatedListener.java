package pl.betstream.bet.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.port.in.UpdateOdds;
import pl.betstream.bet.domain.Odds;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Selections;
import pl.betstream.events.Topics;

/**
 * Consumes {@code odds.updated} into the odds cache. Redelivered events are recognised by their
 * {@code eventId} ({@code processed_events}); the version compare-and-set keeps reordered events from
 * overwriting newer odds. A Redis failure is retried with backoff, then dead-lettered to
 * {@code odds.updated.DLT}.
 */
@Component
public class OddsUpdatedListener {

    private final UpdateOdds updateOdds;

    public OddsUpdatedListener(UpdateOdds updateOdds) {
        this.updateOdds = updateOdds;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link OddsUpdatedEvent} (dead-lettered at once) */
    @KafkaListener(topics = Topics.ODDS_UPDATED)
    public void onMessage(String payload) {
        OddsUpdatedEvent event = EventJson.read(payload, OddsUpdatedEvent.class);
        updateOdds.update(event.eventId(), toOdds(event));
    }

    static Odds toOdds(OddsUpdatedEvent event) {
        return new Odds(event.matchId(), event.market(),
                event.odds().get(Selections.HOME),
                event.odds().get(Selections.DRAW),
                event.odds().get(Selections.AWAY),
                event.version(), event.occurredAt());
    }
}
