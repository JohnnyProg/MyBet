package pl.betstream.wallet.application.port.in;

import java.math.BigDecimal;
import java.util.UUID;

/** wallet-service's side of the bet saga: reserves a placed bet's stake, or rejects the bet. */
public interface ReserveFunds {

    /**
     * Reserves the stake in the user's wallet, or records the rejection; the balance change, the
     * ledger entry and the outcome for bet-service are stored in one transaction. A bet whose stake
     * is already reserved, or an event already processed ({@code eventId}), changes nothing and records
     * no outcome.
     *
     * @throws pl.betstream.wallet.application.ConcurrentWalletUpdateException if the wallet changed
     *         concurrently; nothing was stored and the call can be repeated
     */
    Outcome reserve(UUID eventId, UUID betId, UUID userId, BigDecimal stake);

    /** What happened to the bet's stake. */
    enum Outcome {
        RESERVED,
        REJECTED_INSUFFICIENT_FUNDS,
        REJECTED_WALLET_NOT_FOUND,
        /** A repeated delivery: the stake was reserved before; nothing changed. */
        ALREADY_RESERVED,
        /** The event ({@code eventId}) was processed before; nothing changed. */
        DUPLICATE_EVENT
    }
}
