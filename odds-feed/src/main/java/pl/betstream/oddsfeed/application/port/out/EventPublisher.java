package pl.betstream.oddsfeed.application.port.out;

import pl.betstream.events.MatchEvent;
import pl.betstream.events.OddsUpdatedEvent;

/**
 * Publishes simulator events, keyed by match id, in the order they are called. Implementations
 * may fail by throwing; callers log the failure and carry on.
 */
public interface EventPublisher {

    void publish(MatchEvent event);

    void publish(OddsUpdatedEvent event);
}
