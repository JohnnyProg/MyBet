package pl.betstream.oddsfeed.adapters.outbound;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;
import pl.betstream.oddsfeed.application.port.out.EventPublisher;

/**
 * Publishes simulator events to Kafka as {@link EventJson} strings, keyed by {@code matchId} so all
 * events of a match land on one partition in order. Sends are asynchronous; a send that fails
 * (e.g. broker down past {@code delivery.timeout.ms}) is logged with the match id and event type.
 */
@Component
public class KafkaEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaEventPublisher.class);

    private final KafkaTemplate<String, String> kafkaTemplate;

    public KafkaEventPublisher(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    @Override
    public void publish(MatchEvent event) {
        send(Topics.MATCH_EVENTS, event.matchId(), "match event " + event.type(), EventJson.write(event));
    }

    @Override
    public void publish(OddsUpdatedEvent event) {
        send(Topics.ODDS_UPDATED, event.matchId(), "odds update v" + event.version(), EventJson.write(event));
    }

    private void send(String topic, UUID matchId, String description, String payload) {
        kafkaTemplate.send(topic, matchId.toString(), payload).whenComplete((result, failure) -> {
            if (failure != null) {
                log.warn("Failed to publish {} for match {} to {}: {}", description, matchId, topic,
                        NestedExceptionUtils.getMostSpecificCause(failure).toString());
            }
        });
    }
}
