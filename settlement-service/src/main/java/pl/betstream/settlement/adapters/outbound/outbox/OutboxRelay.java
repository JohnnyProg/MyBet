package pl.betstream.settlement.adapters.outbound.outbox;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pl.betstream.settlement.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.settlement.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.settlement.config.OutboxProperties;

/**
 * Publishes pending outbox records to Kafka: a copy of wallet-service's relay (Stage 5 design D3).
 * Each run, in one database transaction:
 *
 * <ol>
 *   <li>lock the oldest pending records with {@code FOR UPDATE SKIP LOCKED}, so another instance's
 *       relay never takes the same ones;</li>
 *   <li>send them in creation order with their stored topic, key and payload, waiting for Kafka's
 *       acknowledgement ({@code acks=all}) up to the send timeout;</li>
 *   <li>mark each acknowledged record {@code SENT}; stop at the first failure, so the failed record
 *       and the ones after it stay pending and keep their order for the next run.</li>
 * </ol>
 *
 * <p>At-least-once: a crash between the acknowledgement and the commit publishes the record again
 * later, with the same payload and {@code eventId}.
 *
 * <p>Tracing (Stage 7 design D3): a record that stores a trace context is sent inside an
 * {@code outbox publish <topic>} span, child of that context, so the Kafka producer span and the
 * message's {@code traceparent} header continue the trace that wrote the record. Records without (a valid)
 * context are sent in a new trace.
 */
@Component
@ConditionalOnProperty(name = "betstream.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final SpringDataOutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final int batchSize;
    private final long sendTimeoutMs;
    private final OutboxTraceContext traceContext;
    private final Tracer tracer;

    public OutboxRelay(SpringDataOutboxRepository outbox, KafkaTemplate<String, String> kafka,
            TransactionTemplate transaction, Clock clock, OutboxProperties properties,
            OutboxTraceContext traceContext, Tracer tracer) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = transaction;
        this.clock = clock;
        this.batchSize = properties.batchSize();
        this.sendTimeoutMs = properties.sendTimeout().toMillis();
        this.traceContext = traceContext;
        this.tracer = tracer;
    }

    @Scheduled(fixedDelayString = "${betstream.outbox.poll-interval:500ms}")
    public void relay() {
        Integer sent = transaction.execute(status -> publishPending());
        if (sent != null && sent > 0) {
            log.debug("Published {} outbox record(s)", sent);
        }
    }

    /** One run; returns the number of records marked sent. */
    int publishPending() {
        List<OutboxEntity> pending = outbox.lockPending(batchSize);
        int sent = 0;
        for (OutboxEntity record : pending) {
            if (!send(record)) {
                break;
            }
            record.markSent(clock.instant());
            sent++;
        }
        return sent;
    }

    /** Sends {@code record}, inside a span continuing its stored trace if it has one. */
    private boolean send(OutboxEntity record) {
        Span.Builder restored = traceContext.restore(record.traceContext(), "outbox publish " + record.topic());
        if (restored == null) {
            return publish(record);
        }
        Span span = restored.tag("messaging.destination.name", record.topic())
                .tag("betstream.outbox.id", record.getId().toString())
                .start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            boolean sent = publish(record);
            if (!sent) {
                span.tag("error", "not acknowledged");
            }
            return sent;
        } finally {
            span.end();
        }
    }

    private boolean publish(OutboxEntity record) {
        try {
            kafka.send(record.topic(), record.messageKey(), record.payload()).get(sendTimeoutMs, TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logFailure(record, e);
            return false;
        } catch (ExecutionException e) {
            logFailure(record, e.getCause() == null ? e : e.getCause());
            return false;
        } catch (TimeoutException | RuntimeException e) {
            logFailure(record, e);
            return false;
        }
    }

    private static void logFailure(OutboxEntity record, Throwable cause) {
        log.warn("Could not publish outbox record {} to {} (key {}); it stays pending: {}", record.getId(),
                record.topic(), record.messageKey(), cause.toString());
    }
}
