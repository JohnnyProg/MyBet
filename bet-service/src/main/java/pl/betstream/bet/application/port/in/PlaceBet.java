package pl.betstream.bet.application.port.in;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;

/** Places a bet, at most once per idempotency key. */
public interface PlaceBet {

    /**
     * Places the bet, or returns the result of the earlier request with the same idempotency key.
     *
     * @throws pl.betstream.bet.application.RateLimitedException          if the user is over the rate limit
     * @throws pl.betstream.bet.application.RequestInProgressException    if a request with the key is running
     * @throws pl.betstream.bet.application.IdempotencyKeyReusedException if the key was used for another request
     * @throws pl.betstream.bet.domain.MatchNotFoundException             if the match is not in the catalog
     * @throws pl.betstream.bet.domain.MatchClosedException               if the match is finished
     * @throws pl.betstream.bet.domain.OddsChangedException               if the odds are not the expected ones
     * @throws pl.betstream.bet.application.ServiceUnavailableException  if Redis cannot be reached
     */
    PlacementResult place(PlaceBetCommand command);

    /** A request to place a bet, already validated for format by the caller. */
    record PlaceBetCommand(UUID userId, String idempotencyKey, UUID matchId, MatchResult selection,
            BigDecimal stake, BigDecimal expectedOdds) {

        public PlaceBetCommand {
            Objects.requireNonNull(userId, "userId must not be null");
            Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
            Objects.requireNonNull(matchId, "matchId must not be null");
            Objects.requireNonNull(selection, "selection must not be null");
            Objects.requireNonNull(stake, "stake must not be null");
            Objects.requireNonNull(expectedOdds, "expectedOdds must not be null");
        }
    }

    /** The outcome of an accepted request; a replay returns the same value. */
    record PlacementResult(UUID betId, BetStatus status) {

        public PlacementResult {
            Objects.requireNonNull(betId, "betId must not be null");
            Objects.requireNonNull(status, "status must not be null");
        }
    }
}
