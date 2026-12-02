package pl.betstream.bet.application;

/** The idempotency key was already used by another user or with another request body. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String idempotencyKey) {
        super("idempotency key '" + idempotencyKey + "' was already used for a different request");
    }
}
