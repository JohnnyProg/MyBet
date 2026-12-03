package pl.betstream.wallet.application.port.in;

import java.math.BigDecimal;
import java.util.UUID;

/** wallet-service's side of settlement: pays out a won bet or consumes a lost bet's stake. */
public interface SettleFunds {

    /**
     * Settles the bet in its user's wallet, in one transaction: the stake reserved for the bet
     * (taken from the bet's own {@code RESERVE} entry, never from the caller) leaves
     * {@code reserved}; a won bet's {@code payout} is added to {@code available}; one
     * {@code PAYOUT} or {@code SETTLEMENT_LOSS} entry is appended. A bet already settled changes
     * nothing, and so does an event already processed ({@code eventId}).
     *
     * @param payout greater than 0 for a won bet; ignored for a lost one
     * @throws pl.betstream.wallet.application.NoReservationException if the stake of this bet, for
     *         this user, was never reserved; nothing was stored and repeating cannot help
     * @throws pl.betstream.wallet.application.ConcurrentWalletUpdateException if the wallet changed
     *         concurrently; nothing was stored and the call can be repeated
     */
    Outcome settle(UUID eventId, UUID betId, UUID userId, BetResult result, BigDecimal payout);

    /** How the bet ended. */
    enum BetResult {
        WON,
        LOST
    }

    /** What happened in the wallet. */
    enum Outcome {
        PAID_OUT,
        LOSS_RECORDED,
        /** A repeated delivery: the bet was settled before; nothing changed. */
        ALREADY_SETTLED,
        /** The event ({@code eventId}) was processed before; nothing changed. */
        DUPLICATE_EVENT
    }
}
