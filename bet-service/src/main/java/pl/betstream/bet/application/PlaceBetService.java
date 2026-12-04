package pl.betstream.bet.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.bet.application.port.in.PlaceBet;
import pl.betstream.bet.application.port.out.BetAlreadyExistsException;
import pl.betstream.bet.application.port.out.BetMetrics;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.application.port.out.IdempotencyStore;
import pl.betstream.bet.application.port.out.IdempotencyStore.Claimed;
import pl.betstream.bet.application.port.out.IdempotencyStore.Completed;
import pl.betstream.bet.application.port.out.IdempotencyStore.InProgress;
import pl.betstream.bet.application.port.out.IdempotencyStore.Mismatch;
import pl.betstream.bet.application.port.out.MatchRepository;
import pl.betstream.bet.application.port.out.OddsCache;
import pl.betstream.bet.application.port.out.PlacedBets;
import pl.betstream.bet.application.port.out.RateLimiter;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchNotFoundException;
import pl.betstream.bet.domain.Odds;

/**
 * Places bets: rate limit → idempotency claim → placement rules → store bet and outbox record →
 * complete the claim. Any failure after the claim releases it, so a refused request can be retried
 * with the same key.
 *
 * <p>A newly stored bet is announced to live clients ({@link BetStatusNotifier}) and counted
 * ({@link BetMetrics}); a replay is not.
 *
 * <p>The bet id is derived from the idempotency key, so even when the key is lost from the store
 * (expired claim after a crash, Redis restart) a retry cannot create a second bet: its insert hits
 * the primary key and the stored bet is replayed.
 */
public class PlaceBetService implements PlaceBet {

    private static final Logger log = LoggerFactory.getLogger(PlaceBetService.class);
    private static final int SCALE = 2;

    private final RateLimiter rateLimiter;
    private final IdempotencyStore idempotency;
    private final MatchRepository matches;
    private final OddsCache oddsCache;
    private final PlacedBets placedBets;
    private final BetStatusNotifier notifier;
    private final BetMetrics metrics;
    private final Clock clock;

    public PlaceBetService(RateLimiter rateLimiter, IdempotencyStore idempotency, MatchRepository matches,
            OddsCache oddsCache, PlacedBets placedBets, BetStatusNotifier notifier, BetMetrics metrics,
            Clock clock) {
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter must not be null");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency must not be null");
        this.matches = Objects.requireNonNull(matches, "matches must not be null");
        this.oddsCache = Objects.requireNonNull(oddsCache, "oddsCache must not be null");
        this.placedBets = Objects.requireNonNull(placedBets, "placedBets must not be null");
        this.notifier = Objects.requireNonNull(notifier, "notifier must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public PlacementResult place(PlaceBetCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (!rateLimiter.tryAcquire(command.userId())) {
            throw new RateLimitedException(command.userId());
        }
        String key = command.idempotencyKey();
        String fingerprint = fingerprint(command);
        switch (idempotency.claim(key, fingerprint)) {
            case Completed completed -> {
                return completed.result();
            }
            case InProgress ignored -> throw new RequestInProgressException(key);
            case Mismatch ignored -> throw new IdempotencyKeyReusedException(key);
            case Claimed ignored -> {
                // ours: continue below
            }
        }
        try {
            PlacementResult result = placeClaimed(command);
            idempotency.complete(key, fingerprint, result);
            return result;
        } catch (RuntimeException e) {
            release(key, fingerprint, e);
            throw e;
        }
    }

    private PlacementResult placeClaimed(PlaceBetCommand command) {
        Match match = matches.findById(command.matchId())
                .orElseThrow(() -> new MatchNotFoundException(command.matchId()));
        Optional<Odds> odds = oddsCache.find(command.matchId());
        Bet bet = Bet.place(betId(command.idempotencyKey()), command.userId(), match, command.selection(),
                command.stake(), command.expectedOdds(), odds, clock.instant());
        try {
            placedBets.add(bet);
        } catch (BetAlreadyExistsException e) {
            return replayStored(command, bet, e);
        }
        metrics.betPlaced();
        Notifications.send(notifier, bet);
        return new PlacementResult(bet.id(), bet.status());
    }

    /** The key was lost but the bet it created exists: replay it if it is the same bet. */
    private PlacementResult replayStored(PlaceBetCommand command, Bet attempted, BetAlreadyExistsException e) {
        Bet stored = placedBets.findById(attempted.id()).orElseThrow(() -> e);
        boolean same = stored.userId().equals(attempted.userId())
                && stored.matchId().equals(attempted.matchId())
                && stored.selection() == attempted.selection()
                && stored.stake().compareTo(attempted.stake()) == 0;
        if (!same) {
            throw new IdempotencyKeyReusedException(command.idempotencyKey());
        }
        log.info("Bet {} already stored for idempotency key '{}': replaying it", stored.id(),
                command.idempotencyKey());
        return new PlacementResult(stored.id(), stored.status());
    }

    private void release(String key, String fingerprint, RuntimeException cause) {
        try {
            idempotency.release(key, fingerprint);
        } catch (RuntimeException releaseFailure) {
            cause.addSuppressed(releaseFailure);
            log.warn("Could not release idempotency key '{}'; it expires with its in-progress TTL", key,
                    releaseFailure);
        }
    }

    /** The bet id for an idempotency key: a name-based (v3) UUID of {@code "bet:" + key}. */
    static UUID betId(String idempotencyKey) {
        return UUID.nameUUIDFromBytes(("bet:" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * SHA-256 (hex) of {@code userId|matchId|selection|stake|expectedOdds}, amounts at scale 2, so
     * {@code 2.1} and {@code 2.10} are the same request.
     */
    static String fingerprint(PlaceBetCommand command) {
        String canonical = String.join("|",
                command.userId().toString(),
                command.matchId().toString(),
                command.selection().code(),
                amount(command.stake()),
                amount(command.expectedOdds()));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** Scale 2; an amount with more decimals (invalid, refused later) keeps them rather than being rounded. */
    private static String amount(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() <= SCALE ? stripped.setScale(SCALE, RoundingMode.UNNECESSARY) : stripped)
                .toPlainString();
    }
}
