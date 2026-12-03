package pl.betstream.wallet.application;

/**
 * A dependency needed to deposit safely (Redis: idempotency) cannot be reached, so the request is
 * refused rather than processed without that guarantee.
 */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
