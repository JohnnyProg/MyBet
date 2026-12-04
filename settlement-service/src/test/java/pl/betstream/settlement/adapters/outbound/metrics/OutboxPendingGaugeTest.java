package pl.betstream.settlement.adapters.outbound.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import pl.betstream.settlement.adapters.outbound.persistence.OutboxStatus;
import pl.betstream.settlement.adapters.outbound.persistence.SpringDataOutboxRepository;

class OutboxPendingGaugeTest {

    private final SpringDataOutboxRepository outbox = mock(SpringDataOutboxRepository.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OutboxPendingGauge gauge = new OutboxPendingGauge(outbox, registry);

    private double value() {
        return registry.get(OutboxPendingGauge.NAME).gauge().value();
    }

    @Test
    void isUnknownUntilFirstCounted() {
        assertThat(value()).isNaN();
    }

    @Test
    void reportsTheLastCount() {
        when(outbox.countByStatus(OutboxStatus.PENDING)).thenReturn(3L, 0L);

        gauge.refresh();
        assertThat(value()).isEqualTo(3);

        gauge.refresh();
        assertThat(value()).isZero();
    }

    @Test
    void unreadableDatabaseMakesItUnknownWithoutFailing() {
        when(outbox.countByStatus(OutboxStatus.PENDING)).thenReturn(2L)
                .thenThrow(new DataAccessResourceFailureException("database down"));
        gauge.refresh();

        gauge.refresh();

        assertThat(value()).isNaN();
    }
}
