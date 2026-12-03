package pl.betstream.bet.adapters.inbound.kafka;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import pl.betstream.bet.application.port.in.RecordFundsOutcome;
import pl.betstream.bet.domain.RejectionReason;
import pl.betstream.events.EventJson;
import pl.betstream.events.EventSerializationException;
import pl.betstream.events.RejectionReasons;
import pl.betstream.events.Topics;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;

/**
 * Consumes wallet-service's outcomes ({@code wallet.funds-reserved}, {@code wallet.funds-rejected})
 * and applies them to bets. Safe against redelivery: an event already in {@code processed_events}
 * changes nothing, and a bet leaves {@code PENDING} only once. Outcomes for unknown bets and
 * unreadable payloads go to {@code <topic>.DLT} at once.
 */
@Component
public class FundsOutcomeListener {

    private final RecordFundsOutcome recordFundsOutcome;

    public FundsOutcomeListener(RecordFundsOutcome recordFundsOutcome) {
        this.recordFundsOutcome = recordFundsOutcome;
    }

    /** @throws EventSerializationException if the payload is not a valid {@link WalletFundsReservedEvent} (dead-lettered at once) */
    @KafkaListener(topics = Topics.WALLET_FUNDS_RESERVED)
    public void onFundsReserved(String payload) {
        WalletFundsReservedEvent event = EventJson.read(payload, WalletFundsReservedEvent.class);
        recordFundsOutcome.fundsReserved(event.eventId(), event.betId());
    }

    /** @throws EventSerializationException if the payload is not a valid {@link WalletFundsRejectedEvent} (dead-lettered at once) */
    @KafkaListener(topics = Topics.WALLET_FUNDS_REJECTED)
    public void onFundsRejected(String payload) {
        WalletFundsRejectedEvent event = EventJson.read(payload, WalletFundsRejectedEvent.class);
        recordFundsOutcome.fundsRejected(event.eventId(), event.betId(), reason(event.reason()));
    }

    /** The contract's reason string as bet-service's own type (the contract only allows known reasons). */
    static RejectionReason reason(String reason) {
        return switch (reason) {
            case RejectionReasons.INSUFFICIENT_FUNDS -> RejectionReason.INSUFFICIENT_FUNDS;
            case RejectionReasons.WALLET_NOT_FOUND -> RejectionReason.WALLET_NOT_FOUND;
            default -> throw new IllegalArgumentException("unknown rejection reason '" + reason + "'");
        };
    }
}
