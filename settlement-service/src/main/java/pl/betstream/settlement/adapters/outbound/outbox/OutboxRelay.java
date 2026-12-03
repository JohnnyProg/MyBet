package pl.betstream.settlement.adapters.outbound.outbox;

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

    public OutboxRelay(SpringDataOutboxRepository outbox, KafkaTemplate<String, String> kafka,
            TransactionTemplate transaction, Clock clock, OutboxProperties properties) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = transaction;
        this.clock = clock;
        this.batchSize = properties.batchSize();
        this.sendTimeoutMs = properties.sendTimeout().toMillis();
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

    private boolean send(OutboxEntity record) {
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
