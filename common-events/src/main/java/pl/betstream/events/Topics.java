package pl.betstream.events;

/** Kafka topic names. Each constant documents the key its messages carry. */
public final class Topics {

    /** {@link MatchEvent} payloads, keyed by {@code matchId}. */
    public static final String MATCH_EVENTS = "match.events";
    /** {@link OddsUpdatedEvent} payloads, keyed by {@code matchId}. */
    public static final String ODDS_UPDATED = "odds.updated";
    /** {@link BetPlacedEvent} payloads, keyed by {@code betId}. */
    public static final String BET_PLACED = "bet.placed";
    /** {@link WalletFundsReservedEvent} payloads, keyed by {@code betId}. */
    public static final String WALLET_FUNDS_RESERVED = "wallet.funds-reserved";
    /** {@link WalletFundsRejectedEvent} payloads, keyed by {@code betId}. */
    public static final String WALLET_FUNDS_REJECTED = "wallet.funds-rejected";
    /** {@link BetAcceptedEvent} payloads, keyed by {@code matchId}, so one match's accepted bets stay in order. */
    public static final String BET_ACCEPTED = "bet.accepted";
    /** {@link BetSettledEvent} payloads, keyed by {@code betId}. */
    public static final String BET_SETTLED = "bet.settled";

    private Topics() {
    }
}
