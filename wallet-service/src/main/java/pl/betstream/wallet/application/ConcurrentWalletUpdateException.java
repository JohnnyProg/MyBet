package pl.betstream.wallet.application;

import java.util.UUID;

/** The wallet was changed by another operation since it was read; nothing was written. Retrying is safe. */
public class ConcurrentWalletUpdateException extends RuntimeException {

    private final UUID userId;

    public ConcurrentWalletUpdateException(UUID userId, Throwable cause) {
        super("wallet of user " + userId + " was updated concurrently", cause);
        this.userId = userId;
    }

    public UUID userId() {
        return userId;
    }
}
