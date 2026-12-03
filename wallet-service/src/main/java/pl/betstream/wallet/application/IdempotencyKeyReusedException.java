package pl.betstream.wallet.application;

/** The idempotency key was already used for another user or another amount. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String idempotencyKey) {
        super("idempotency key '" + idempotencyKey + "' was already used for a different request");
    }
}
