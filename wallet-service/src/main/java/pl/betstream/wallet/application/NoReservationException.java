package pl.betstream.wallet.application;

import java.util.UUID;

/**
 * A settlement names a bet whose stake this wallet never reserved (or reserved for another user).
 * Nothing was written; retrying cannot help.
 */
public class NoReservationException extends RuntimeException {

    public NoReservationException(UUID betId, UUID userId) {
        super("no reserved stake of bet " + betId + " for user " + userId);
    }
}
