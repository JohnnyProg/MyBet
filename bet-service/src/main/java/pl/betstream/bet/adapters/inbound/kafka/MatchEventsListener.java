package pl.betstream.bet.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.port.in.RecordMatchEvent;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.Topics;

/**
 * Consumes {@code match.events} into the match catalog. Redelivered events are recognised by their
 * {@code eventId} ({@code processed_events}), and the forward-only status makes replays harmless too.
 * Failures are retried with backoff, then dead-lettered to {@code match.events.DLT}.
 */
@Component
public class MatchEventsListener {

    private final RecordMatchEvent recordMatchEvent;

    public MatchEventsListener(RecordMatchEvent recordMatchEvent) {
        this.recordMatchEvent = recordMatchEvent;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link MatchEvent} (dead-lettered at once) */
    @KafkaListener(topics = Topics.MATCH_EVENTS)
    public void onMessage(String payload) {
        MatchEvent event = EventJson.read(payload, MatchEvent.class);
        recordMatchEvent.record(event.eventId(), toSnapshot(event));
    }

    static MatchSnapshot toSnapshot(MatchEvent event) {
        return new MatchSnapshot(event.matchId(), event.homeTeam(), event.awayTeam(), event.kickoffAt(),
                status(event), event.result() == null ? null : MatchResult.fromCode(event.result()));
    }

    private static MatchStatus status(MatchEvent event) {
        return switch (event.type()) {
            case CREATED -> MatchStatus.CREATED;
            case STARTED -> MatchStatus.STARTED;
            case FINISHED -> MatchStatus.FINISHED;
        };
    }
}
