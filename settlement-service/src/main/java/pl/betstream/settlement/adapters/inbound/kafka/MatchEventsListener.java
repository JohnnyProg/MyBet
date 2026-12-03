package pl.betstream.settlement.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.Topics;
import pl.betstream.settlement.application.port.in.SettleMatch;

/**
 * Consumes {@code match.events} (group {@code settlement-service}) and settles the bets of each
 * finished match. {@code CREATED} and {@code STARTED} events are ignored and write nothing. Safe
 * against redelivery: a {@code FINISHED} event already in {@code processed_events} changes nothing,
 * and a repeated result settles nothing again. Failures are retried with backoff, then dead-lettered
 * to {@code match.events.DLT}.
 */
@Component
public class MatchEventsListener {

    private final SettleMatch settleMatch;

    public MatchEventsListener(SettleMatch settleMatch) {
        this.settleMatch = settleMatch;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link MatchEvent} (dead-lettered at once) */
    @KafkaListener(topics = Topics.MATCH_EVENTS)
    public void onMessage(String payload) {
        MatchEvent event = EventJson.read(payload, MatchEvent.class);
        if (event.type() == MatchEventType.FINISHED) {
            settleMatch.finished(event.eventId(), event.matchId(), event.result());
        }
    }
}
