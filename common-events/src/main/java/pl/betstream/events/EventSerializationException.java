package pl.betstream.events;

/**
 * An event could not be written to or read from its JSON wire format: the payload is not valid
 * JSON, misses required fields, or violates an event's validation rules. Not retryable.
 */
public class EventSerializationException extends RuntimeException {

    public EventSerializationException(String message, Throwable cause) {
        super(message, cause);
    }
}
