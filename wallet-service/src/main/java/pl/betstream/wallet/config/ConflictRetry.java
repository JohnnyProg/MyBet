package pl.betstream.wallet.config;

import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.retry.RetryCallback;
import org.springframework.retry.RetryContext;
import org.springframework.retry.RetryListener;
import org.springframework.retry.support.RetryTemplate;
import pl.betstream.wallet.application.ConcurrentWalletUpdateException;

/**
 * Repeats a whole wallet use case call when it lost an optimistic-lock conflict (Stage 6 design D6).
 * Every attempt is a new call, so a new transaction reading the current balances; only conflicts are
 * retried, every other failure propagates at once. When all attempts lose, the last conflict propagates.
 */
public class ConflictRetry {

    private static final Logger log = LoggerFactory.getLogger(ConflictRetry.class);

    private final RetryTemplate template;

    public ConflictRetry(WalletProperties.ConflictRetry settings) {
        this.template = RetryTemplate.builder()
                .maxAttempts(settings.maxAttempts())
                .exponentialBackoff(settings.initialInterval(), settings.multiplier(), settings.maxInterval(), true)
                .retryOn(List.of(ConcurrentWalletUpdateException.class, OptimisticLockingFailureException.class))
                .withListener(new RetryListener() {
                    @Override
                    public <T, E extends Throwable> void onError(RetryContext context, RetryCallback<T, E> callback,
                            Throwable throwable) {
                        log.debug("Wallet conflict on attempt {}: {}", context.getRetryCount(), throwable.getMessage());
                    }
                })
                .build();
    }

    public <T> T run(Supplier<T> call) {
        return template.execute(context -> call.get());
    }
}
