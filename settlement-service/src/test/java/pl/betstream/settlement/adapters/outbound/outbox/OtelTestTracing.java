package pl.betstream.settlement.adapters.outbound.outbox;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelBaggageManager;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.util.List;

/** A real OpenTelemetry tracer and W3C propagator behind Micrometer's API, as in production (no export). */
final class OtelTestTracing {

    final Tracer tracer;
    final Propagator propagator;

    OtelTestTracing() {
        io.opentelemetry.api.trace.Tracer otel = SdkTracerProvider.builder().build().get("test");
        OtelCurrentTraceContext current = new OtelCurrentTraceContext();
        this.tracer = new OtelTracer(otel, current, event -> { }, new OtelBaggageManager(current, List.of(), List.of()));
        this.propagator = new OtelPropagator(ContextPropagators.create(W3CTraceContextPropagator.getInstance()), otel);
    }

    OutboxTraceContext outboxTraceContext() {
        return new OutboxTraceContext(tracer, propagator);
    }
}
