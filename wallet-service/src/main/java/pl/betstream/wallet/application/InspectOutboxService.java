package pl.betstream.wallet.application;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import pl.betstream.wallet.application.port.in.InspectOutbox;
import pl.betstream.wallet.application.port.out.OutboxRecordView;
import pl.betstream.wallet.application.port.out.OutboxRecords;
import pl.betstream.wallet.application.port.out.OutboxState;

public class InspectOutboxService implements InspectOutbox {

    private final OutboxRecords records;

    public InspectOutboxService(OutboxRecords records) {
        this.records = Objects.requireNonNull(records, "records must not be null");
    }

    @Override
    public List<OutboxRecordView> recent(Optional<OutboxState> status, int limit) {
        Objects.requireNonNull(status, "status must not be null");
        // The web layer validates too; this guard keeps the port honest for any other caller.
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between " + MIN_LIMIT + " and " + MAX_LIMIT);
        }
        return records.findRecent(status, limit);
    }
}
