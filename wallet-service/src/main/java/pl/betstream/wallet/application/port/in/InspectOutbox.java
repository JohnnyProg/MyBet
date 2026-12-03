package pl.betstream.wallet.application.port.in;

import java.util.List;
import java.util.Optional;
import pl.betstream.wallet.application.port.out.OutboxRecordView;
import pl.betstream.wallet.application.port.out.OutboxState;

/** Read-only look at wallet-service's outbox (local demo / operator use). */
public interface InspectOutbox {

    int MIN_LIMIT = 1;
    int MAX_LIMIT = 500;

    /**
     * The newest outbox records, newest first.
     *
     * @param status only records in this state, or all if empty
     * @param limit  how many at most, {@value #MIN_LIMIT}..{@value #MAX_LIMIT}
     * @throws IllegalArgumentException if {@code limit} is out of range
     */
    List<OutboxRecordView> recent(Optional<OutboxState> status, int limit);
}
