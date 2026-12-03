package pl.betstream.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * The JSON wire format shared by every producer and consumer of BetStream events.
 *
 * <ul>
 *   <li>timestamps are ISO-8601 UTC strings, never numbers;</li>
 *   <li>unknown fields are ignored (tolerant reader), so producers can add optional fields;</li>
 *   <li>decimal numbers are read as {@link java.math.BigDecimal}, never binary floating point;</li>
 *   <li>no type information or class names appear in the payload.</li>
 * </ul>
 *
 * <p>Deserialization runs the events' validating constructors, so an invalid payload fails with
 * {@link EventSerializationException} instead of producing a partial event. When Jackson itself
 * rejects a value (e.g. an unknown enum constant), the message starts with the field's name.
 */
public final class EventJson {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private EventJson() {
    }

    /** Serializes an event to its JSON payload. */
    public static String write(Object event) {
        try {
            return MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new EventSerializationException(
                    "cannot serialize " + event.getClass().getSimpleName() + ": " + e.getOriginalMessage(), e);
        }
    }

    /** Deserializes and validates a JSON payload as an event of the given type. */
    public static <T> T read(String json, Class<T> type) {
        if (json == null) {
            throw new EventSerializationException("cannot read " + type.getSimpleName() + ": payload is null", null);
        }
        try {
            return MAPPER.readValue(json, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new EventSerializationException(
                    "cannot read " + type.getSimpleName() + ": " + rootMessage(e), e);
        }
    }

    private static String fieldPath(JsonMappingException e) {
        StringBuilder path = new StringBuilder();
        for (JsonMappingException.Reference reference : e.getPath()) {
            if (reference.getFieldName() != null) {
                path.append(path.isEmpty() ? "" : ".").append(reference.getFieldName());
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        return path.toString();
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root instanceof JsonMappingException jme && !jme.getPath().isEmpty()) {
            // Name the offending field, e.g. "outcome: Cannot deserialize value of type BetOutcome ..."
            return fieldPath(jme) + ": " + jme.getOriginalMessage();
        }
        if (root instanceof JsonProcessingException jpe) {
            return jpe.getOriginalMessage();
        }
        return root.getMessage();
    }
}
