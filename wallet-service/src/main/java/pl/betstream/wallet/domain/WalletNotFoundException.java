package pl.betstream.wallet.domain;

import java.util.UUID;

/** The user has no wallet (never deposited). */
public class WalletNotFoundException extends RuntimeException {

    private final UUID userId;

    public WalletNotFoundException(UUID userId) {
        super("wallet of user " + userId + " not found");
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
