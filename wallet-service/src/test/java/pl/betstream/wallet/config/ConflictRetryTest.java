package pl.betstream.wallet.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import pl.betstream.wallet.application.ConcurrentWalletUpdateException;

class ConflictRetryTest {

    private final ConflictRetry retry = new ConflictRetry(
            new WalletProperties.ConflictRetry(3, Duration.ofMillis(1), 2.0, Duration.ofMillis(5)));
    private final AtomicInteger calls = new AtomicInteger();

    @Test
    void conflictIsRetriedUntilItSucceeds() {
        String result = retry.run(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new ConcurrentWalletUpdateException(UUID.randomUUID(), null);
            }
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(calls).hasValue(3);
    }

    @Test
    void springOptimisticLockFailureIsRetriedToo() {
        retry.run(() -> {
            if (calls.incrementAndGet() == 1) {
                throw new ObjectOptimisticLockingFailureException("WalletEntity", UUID.randomUUID());
            }
            return null;
        });

        assertThat(calls).hasValue(2);
    }

    @Test
    void retriesAreBoundedAndTheLastConflictPropagates() {
        assertThatThrownBy(() -> retry.run(() -> {
            calls.incrementAndGet();
            throw new ConcurrentWalletUpdateException(UUID.randomUUID(), null);
        })).isInstanceOf(ConcurrentWalletUpdateException.class);

        assertThat(calls).hasValue(3);
    }

    @Test
    void otherFailuresAreNotRetried() {
        assertThatThrownBy(() -> retry.run(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("outbox down");
        })).hasMessage("outbox down");

        assertThat(calls).hasValue(1);
    }

    @Test
    void invalidSettingsAreRefused() {
        assertThatThrownBy(() -> new WalletProperties.ConflictRetry(0, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
