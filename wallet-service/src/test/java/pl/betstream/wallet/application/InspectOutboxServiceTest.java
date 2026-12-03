package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.application.port.out.OutboxRecordView;
import pl.betstream.wallet.application.port.out.OutboxRecords;
import pl.betstream.wallet.application.port.out.OutboxState;

class InspectOutboxServiceTest {

    /** Records the arguments of the last call and returns a fixed list. */
    private static final class RecordingOutboxRecords implements OutboxRecords {
        final List<Object[]> calls = new ArrayList<>();
        final List<OutboxRecordView> result = List.of(new OutboxRecordView(UUID.randomUUID(), UUID.randomUUID(),
                "wallet.funds-reserved", "key", OutboxState.PENDING, Instant.parse("2026-12-03T10:00:00Z"), null, "{}"));

        @Override
        public List<OutboxRecordView> findRecent(Optional<OutboxState> status, int limit) {
            calls.add(new Object[] {status, limit});
            return result;
        }
    }

    private final RecordingOutboxRecords records = new RecordingOutboxRecords();
    private final InspectOutboxService service = new InspectOutboxService(records);

    @Test
    void delegatesStatusFilterAndLimit() {
        List<OutboxRecordView> found = service.recent(Optional.of(OutboxState.SENT), 10);

        assertThat(found).isSameAs(records.result);
        assertThat(records.calls).singleElement()
                .satisfies(call -> assertThat(call).containsExactly(Optional.of(OutboxState.SENT), 10));
    }

    @Test
    void delegatesWithoutFilter() {
        service.recent(Optional.empty(), 500);

        assertThat(records.calls).singleElement()
                .satisfies(call -> assertThat(call).containsExactly(Optional.empty(), 500));
    }

    @Test
    void rejectsLimitOutOfRange() {
        assertThatThrownBy(() -> service.recent(Optional.empty(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recent(Optional.empty(), 501)).isInstanceOf(IllegalArgumentException.class);
        assertThat(records.calls).isEmpty();
    }
}
