package pl.betstream.wallet.domain;

import java.math.BigDecimal;
import java.util.UUID;

/** A wallet's available balance is lower than the amount to reserve. */
public class InsufficientFundsException extends RuntimeException {

    private final UUID userId;

    public InsufficientFundsException(UUID userId, BigDecimal available, BigDecimal requested) {
        super("wallet of user " + userId + " has available " + available.toPlainString()
                + ", lower than " + requested.toPlainString());
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
