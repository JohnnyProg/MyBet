package pl.betstream.wallet.application.port.in;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Deposits money into a user's wallet, at most once per idempotency key; the first deposit opens the wallet. */
public interface Deposit {

    /**
     * Credits the wallet, or returns the result of the earlier request with the same idempotency key.
     *
     * @throws pl.betstream.wallet.application.RequestInProgressException      if a request with the key is running
     * @throws pl.betstream.wallet.application.IdempotencyKeyReusedException   if the key was used for another request
     * @throws pl.betstream.wallet.application.ConcurrentWalletUpdateException if the wallet changed concurrently
     * @throws pl.betstream.wallet.application.ServiceUnavailableException    if Redis cannot be reached
     */
    DepositResult deposit(UUID userId, String idempotencyKey, BigDecimal amount);

    /** The outcome of a deposit; a replay returns the same value. */
    record DepositResult(UUID depositId, UUID userId, BigDecimal amount, Instant createdAt) {

        public DepositResult {
            Objects.requireNonNull(depositId, "depositId must not be null");
            Objects.requireNonNull(userId, "userId must not be null");
            Objects.requireNonNull(amount, "amount must not be null");
            Objects.requireNonNull(createdAt, "createdAt must not be null");
        }
    }
}
