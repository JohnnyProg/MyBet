package pl.betstream.wallet.application.port.out;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Records the outcome of a funds reservation for bet-service. Calls join the caller's
 * {@link Transactions transaction}, so an outcome is stored together with the balance change.
 */
public interface FundsOutcomes {

    /** The stake of the bet was reserved. */
    void reserved(UUID betId, UUID userId, BigDecimal amount);

    /** The stake of the bet could not be reserved. */
    void rejected(UUID betId, UUID userId, BigDecimal amount, RejectionReason reason);

    /** Why a stake could not be reserved. */
    enum RejectionReason {
        INSUFFICIENT_FUNDS,
        WALLET_NOT_FOUND
    }
}
