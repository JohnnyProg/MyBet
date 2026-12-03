package pl.betstream.wallet.adapters.outbound.outbox;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import pl.betstream.events.RejectionReasons;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;
import pl.betstream.wallet.application.port.out.FundsOutcomes.RejectionReason;

/** Builds the funds outcome contract payloads; the contract types stay in the adapters. */
public final class FundsEventMapper {

    private FundsEventMapper() {
    }

    public static WalletFundsReservedEvent reserved(UUID eventId, UUID betId, UUID userId, BigDecimal amount,
            Instant occurredAt) {
        return new WalletFundsReservedEvent(eventId, betId, userId, amount, occurredAt);
    }

    public static WalletFundsRejectedEvent rejected(UUID eventId, UUID betId, UUID userId, BigDecimal amount,
            RejectionReason reason, Instant occurredAt) {
        return new WalletFundsRejectedEvent(eventId, betId, userId, amount, reason(reason), occurredAt);
    }

    static String reason(RejectionReason reason) {
        return switch (reason) {
            case INSUFFICIENT_FUNDS -> RejectionReasons.INSUFFICIENT_FUNDS;
            case WALLET_NOT_FOUND -> RejectionReasons.WALLET_NOT_FOUND;
        };
    }
}
