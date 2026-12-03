package pl.betstream.wallet.application;

/** A request with the same idempotency key is still being processed. */
public class RequestInProgressException extends RuntimeException {

    public RequestInProgressException(String idempotencyKey) {
        super("a request with idempotency key '" + idempotencyKey + "' is in progress");
    }
}
