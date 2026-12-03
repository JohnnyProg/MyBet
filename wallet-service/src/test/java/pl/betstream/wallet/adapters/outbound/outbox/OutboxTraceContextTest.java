package pl.betstream.wallet.adapters.outbound.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;

class OutboxTraceContextTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String TRACEPARENT = "00-" + TRACE_ID + "-b7ad6b7169203331-01";

    private final OtelTestTracing tracing = new OtelTestTracing();
    private final OutboxTraceContext context = tracing.outboxTraceContext();

    @Test
    void capturesNothingWithoutAnActiveSpan() {
        assertThat(context.capture()).isNull();
    }

    @Test
    void capturesTheCurrentSpansTraceparent() {
        Span span = tracing.tracer.nextSpan().name("request").start();
        try (Tracer.SpanInScope ignored = tracing.tracer.withSpan(span)) {
            assertThat(context.capture()).isEqualTo("{\"traceparent\":\"00-" + span.context().traceId() + "-"
                    + span.context().spanId() + "-01\"}");
        } finally {
            span.end();
        }
    }

    @Test
    void restoresAChildOfTheStoredContext() {
        Span restored = context.restore("{\"traceparent\":\"" + TRACEPARENT + "\"}", "outbox publish wallet.funds-reserved")
                .start();

        assertThat(restored.context().traceId()).isEqualTo(TRACE_ID);
        assertThat(restored.context().parentId()).isEqualTo("b7ad6b7169203331");
        restored.end();
    }

    @Test
    void roundTripKeepsTheTraceAndTracestate() {
        Span parent = context.restore("{\"traceparent\":\"" + TRACEPARENT + "\",\"tracestate\":\"vendor=x\"}", "p")
                .start();
        String captured;
        try (Tracer.SpanInScope ignored = tracing.tracer.withSpan(parent)) {
            captured = context.capture();
        } finally {
            parent.end();
        }

        assertThat(captured).contains(TRACE_ID).contains("\"tracestate\":\"vendor=x\"");
    }

    @Test
    void ignoresAbsentOrMalformedContexts() {
        assertThat(context.restore(null, "x")).isNull();
        assertThat(context.restore("not json", "x")).isNull();
        assertThat(context.restore("{}", "x")).isNull();
        assertThat(context.restore("{\"traceparent\":\"00-garbage-01\"}", "x")).isNull();
        assertThat(context.restore("{\"traceparent\":\"00-" + "0".repeat(32) + "-b7ad6b7169203331-01\"}", "x"))
                .isNull();
    }

    @Test
    void oversizedTracestateIsDroppedToFitTheColumn() {
        Span parent = context.restore("{\"traceparent\":\"" + TRACEPARENT + "\",\"tracestate\":\"v="
                + "a".repeat(600) + "\"}", "p").start();
        String captured;
        try (Tracer.SpanInScope ignored = tracing.tracer.withSpan(parent)) {
            captured = context.capture();
        } finally {
            parent.end();
        }

        assertThat(captured).hasSizeLessThanOrEqualTo(OutboxTraceContext.MAX_LENGTH).contains(TRACE_ID)
                .doesNotContain("tracestate");
    }

    @Test
    void capturesNothingWhenTracingIsDisabled() {
        OutboxTraceContext disabled = new OutboxTraceContext(Tracer.NOOP, Propagator.NOOP);

        assertThat(disabled.capture()).isNull();
    }
}
