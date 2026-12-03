package pl.betstream.wallet.adapters.outbound.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.tracing.Span;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.TransactionDefinition;
import pl.betstream.wallet.adapters.outbound.persistence.OutboxEntity;
import pl.betstream.wallet.adapters.outbound.persistence.OutboxStatus;
import pl.betstream.wallet.adapters.outbound.persistence.SpringDataOutboxRepository;
import pl.betstream.wallet.config.OutboxProperties;

/** Relay logic with a mocked KafkaTemplate; the repository returns pending records like the SQL query. */
class OutboxRelayTest {

    private static final Instant NOW = Instant.parse("2026-12-02T12:00:05Z");

    private final List<OutboxEntity> table = new ArrayList<>();
    private final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OtelTestTracing tracing = new OtelTestTracing();
    private final OutboxRelay relay = new OutboxRelay(repository, kafka, new TransactionTemplate(new NoOpTransactions()),
            Clock.fixed(NOW, ZoneOffset.UTC), new OutboxProperties(true, null, 100, Duration.ofMillis(200)),
            tracing.outboxTraceContext(), tracing.tracer);

    private OutboxEntity a;
    private OutboxEntity b;
    private OutboxEntity c;

    @BeforeEach
    void threePendingRecords() {
        a = record("a", "2026-12-02T12:00:01Z");
        b = record("b", "2026-12-02T12:00:02Z");
        c = record("c", "2026-12-02T12:00:03Z");
        when(repository.lockPending(anyInt())).thenAnswer(invocation -> table.stream()
                .filter(r -> r.status() == OutboxStatus.PENDING)
                .limit(invocation.<Integer>getArgument(0))
                .toList());
    }

    private OutboxEntity record(String key, String createdAt) {
        return record(key, createdAt, null);
    }

    private OutboxEntity record(String key, String createdAt, String traceContext) {
        OutboxEntity entity = OutboxEntity.pending(UUID.randomUUID(), UUID.randomUUID(), "wallet.funds-reserved", key,
                "{\"payload\":\"" + key + "\"}", Instant.parse(createdAt), traceContext);
        table.add(entity);
        return entity;
    }

    private static CompletableFuture<SendResult<String, String>> ok() {
        return CompletableFuture.completedFuture(null);
    }

    private static CompletableFuture<SendResult<String, String>> failed() {
        return CompletableFuture.failedFuture(new org.apache.kafka.common.errors.TimeoutException("broker down"));
    }

    @Test
    void sendsInOrderWithKeyAndPayloadAndMarksSent() {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(ok());

        relay.relay();

        InOrder order = inOrder(kafka);
        order.verify(kafka).send("wallet.funds-reserved", "a", "{\"payload\":\"a\"}");
        order.verify(kafka).send("wallet.funds-reserved", "b", "{\"payload\":\"b\"}");
        order.verify(kafka).send("wallet.funds-reserved", "c", "{\"payload\":\"c\"}");
        assertThat(table).allSatisfy(r -> {
            assertThat(r.status()).isEqualTo(OutboxStatus.SENT);
            assertThat(r.sentAt()).isEqualTo(NOW);
        });
    }

    @Test
    void failureStopsTheRunAndLeavesLaterRecordsPending() {
        when(kafka.send("wallet.funds-reserved", "a", "{\"payload\":\"a\"}")).thenReturn(ok());
        when(kafka.send("wallet.funds-reserved", "b", "{\"payload\":\"b\"}")).thenReturn(failed());

        relay.relay();

        verify(kafka, never()).send("wallet.funds-reserved", "c", "{\"payload\":\"c\"}");
        assertThat(a.status()).isEqualTo(OutboxStatus.SENT);
        assertThat(b.status()).isEqualTo(OutboxStatus.PENDING);
        assertThat(b.sentAt()).isNull();
        assertThat(c.status()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void nextRunAfterRecoverySendsTheRestInOrder() {
        when(kafka.send("wallet.funds-reserved", "a", "{\"payload\":\"a\"}")).thenReturn(ok());
        when(kafka.send("wallet.funds-reserved", "b", "{\"payload\":\"b\"}")).thenReturn(failed(), ok());
        when(kafka.send("wallet.funds-reserved", "c", "{\"payload\":\"c\"}")).thenReturn(ok());
        relay.relay();

        relay.relay();

        InOrder order = inOrder(kafka);
        order.verify(kafka).send("wallet.funds-reserved", "a", "{\"payload\":\"a\"}");
        order.verify(kafka, times(2)).send("wallet.funds-reserved", "b", "{\"payload\":\"b\"}");
        order.verify(kafka).send("wallet.funds-reserved", "c", "{\"payload\":\"c\"}");
        verify(kafka, times(1)).send("wallet.funds-reserved", "a", "{\"payload\":\"a\"}");
        assertThat(table).allSatisfy(r -> assertThat(r.status()).isEqualTo(OutboxStatus.SENT));
    }

    @Test
    void unconfirmedSendTimesOutAndStaysPending() {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(new CompletableFuture<>());

        relay.relay();

        verify(kafka, times(1)).send(anyString(), anyString(), anyString());
        assertThat(table).allSatisfy(r -> assertThat(r.status()).isEqualTo(OutboxStatus.PENDING));
    }

    @Test
    void synchronousSendFailureStaysPending() {
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenThrow(new org.apache.kafka.common.KafkaException("metadata not available"));

        relay.relay();

        assertThat(table).allSatisfy(r -> assertThat(r.status()).isEqualTo(OutboxStatus.PENDING));
    }

    @Test
    void batchSizeLimitsTheRun() {
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(ok());
        OutboxRelay small = new OutboxRelay(repository, kafka, new TransactionTemplate(new NoOpTransactions()),
                Clock.fixed(NOW, ZoneOffset.UTC), new OutboxProperties(true, null, 2, null),
                tracing.outboxTraceContext(), tracing.tracer);

        small.relay();

        verify(repository).lockPending(2);
        assertThat(c.status()).isEqualTo(OutboxStatus.PENDING);
    }

    @Test
    void sendsARecordInsideAChildSpanOfItsStoredTrace() {
        table.clear();
        OutboxEntity traced = record("t", "2026-12-02T12:00:04Z",
                "{\"traceparent\":\"00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01\"}");
        List<String> activeDuringSend = new ArrayList<>();
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            Span current = tracing.tracer.currentSpan();
            activeDuringSend.add(current == null ? null : current.context().traceId() + "/" + current.context().parentId());
            return ok();
        });

        relay.relay();

        assertThat(activeDuringSend).containsExactly("0af7651916cd43dd8448eb211c80319c/b7ad6b7169203331");
        assertThat(traced.status()).isEqualTo(OutboxStatus.SENT);
        assertThat(tracing.tracer.currentSpan()).as("span scope closed after the send").isNull();
    }

    @Test
    void recordWithoutOrWithMalformedContextIsSentInANewTraceAndMarkedSent() {
        table.clear();
        OutboxEntity malformed = record("m", "2026-12-02T12:00:04Z", "{\"traceparent\":\"garbage\"}");
        OutboxEntity untraced = record("u", "2026-12-02T12:00:05Z", null);
        List<Span> activeDuringSend = new ArrayList<>();
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            activeDuringSend.add(tracing.tracer.currentSpan());
            return ok();
        });

        relay.relay();

        assertThat(activeDuringSend).containsExactly(null, null);
        verify(kafka).send("wallet.funds-reserved", "m", "{\"payload\":\"m\"}");
        assertThat(malformed.status()).isEqualTo(OutboxStatus.SENT);
        assertThat(untraced.status()).isEqualTo(OutboxStatus.SENT);
    }

    @Test
    void failedTracedSendStaysPendingAndClosesItsSpan() {
        table.clear();
        OutboxEntity traced = record("t", "2026-12-02T12:00:04Z",
                "{\"traceparent\":\"00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01\"}");
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(failed());

        relay.relay();

        assertThat(traced.status()).isEqualTo(OutboxStatus.PENDING);
        assertThat(tracing.tracer.currentSpan()).isNull();
    }

    /** A transaction manager that does nothing, so TransactionTemplate just runs the callback. */
    private static final class NoOpTransactions extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
