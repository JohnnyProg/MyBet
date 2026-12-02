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
 * Consumes {@code match.events} into the match catalog. Idempotent by construction (forward-only
 * status), so redelivered and replayed events are harmless.
 */
@Component
public class MatchEventsListener {

    private final RecordMatchEvent recordMatchEvent;

    public MatchEventsListener(RecordMatchEvent recordMatchEvent) {
        this.recordMatchEvent = recordMatchEvent;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link MatchEvent} (not retried) */
    @KafkaListener(topics = Topics.MATCH_EVENTS)
    public void onMessage(String payload) {
        recordMatchEvent.record(toSnapshot(EventJson.read(payload, MatchEvent.class)));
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
