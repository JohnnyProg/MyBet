package pl.betstream.settlement.adapters.outbound.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

/**
 * Carries the W3C trace context through the {@code outbox} table (Stage 7 design D3), so a record is
 * published as a continuation of the trace that wrote it, even when it waits in the table across a Kafka
 * outage or a restart.
 *
 * <ul>
 *   <li>{@link #capture()} — called by outbox writers inside the business transaction: the current
 *       span's propagation headers ({@code traceparent}, {@code tracestate}) as JSON, or {@code null}
 *       when no trace is active;</li>
 *   <li>{@link #restore} — called by the relay: a builder of a new span whose parent is the stored
 *       context, or {@code null} when nothing (valid) was stored, so the record goes out in a new
 *       trace.</li>
 * </ul>
 *
 * <p>Never throws: tracing must not affect writing or publishing records.
 */
@Component
public class OutboxTraceContext {

    private static final Logger log = LoggerFactory.getLogger(OutboxTraceContext.class);

    /** Matches {@code trace_context varchar(512)} (migration V3). */
    static final int MAX_LENGTH = 512;

    static final String TRACEPARENT = "traceparent";

    /** version-traceId-spanId-flags; all-zero trace or span ids are invalid (W3C Trace Context). */
    private static final Pattern VALID_TRACEPARENT =
            Pattern.compile("^[0-9a-f]{2}-(?!0{32})[0-9a-f]{32}-(?!0{16})[0-9a-f]{16}-[0-9a-f]{2}$");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> HEADERS = new TypeReference<>() { };

    private final Tracer tracer;
    private final Propagator propagator;

    /**
     * With tracing disabled (e.g. most tests) Spring Boot provides no {@link Propagator}, and slice tests no
     * {@link Tracer}: nothing is captured or restored then.
     */
    @Autowired
    public OutboxTraceContext(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        this(tracer.getIfAvailable(() -> Tracer.NOOP), propagator.getIfAvailable(() -> Propagator.NOOP));
    }

    OutboxTraceContext(Tracer tracer, Propagator propagator) {
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** The current trace context as JSON of W3C headers, or {@code null} if no span is active. */
    @Nullable
    public String capture() {
        try {
            Span span = tracer.currentSpan();
            if (span == null) {
                return null;
            }
            Map<String, String> headers = new LinkedHashMap<>();
            propagator.inject(span.context(), headers, Map::put);
            if (!headers.containsKey(TRACEPARENT)) {
                return null;
            }
            String json = JSON.writeValueAsString(headers);
            if (json.length() > MAX_LENGTH) {
                // An oversized tracestate: the traceparent alone still links the trace.
                json = JSON.writeValueAsString(Map.of(TRACEPARENT, headers.get(TRACEPARENT)));
            }
            return json;
        } catch (RuntimeException | JsonProcessingException e) {
            log.debug("Could not capture the trace context for an outbox record: {}", e.toString());
            return null;
        }
    }

    /**
     * A builder of a span named {@code name}, child of the stored context; {@code null} if
     * {@code stored} is {@code null} or not a valid context.
     */
    @Nullable
    public Span.Builder restore(@Nullable String stored, String name) {
        if (stored == null) {
            return null;
        }
        try {
            Map<String, String> headers = JSON.readValue(stored, HEADERS);
            String traceparent = headers.get(TRACEPARENT);
            if (traceparent == null || !VALID_TRACEPARENT.matcher(traceparent).matches()) {
                log.debug("Ignoring an invalid stored trace context: {}", stored);
                return null;
            }
            return propagator.extract(headers, Map::get).name(name);
        } catch (RuntimeException | JsonProcessingException e) {
            log.debug("Ignoring an unreadable stored trace context '{}': {}", stored, e.toString());
            return null;
        }
    }
}
