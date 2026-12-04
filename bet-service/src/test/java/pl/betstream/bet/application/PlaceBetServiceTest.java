package pl.betstream.bet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.betstream.bet.application.port.in.PlaceBet.PlaceBetCommand;
import pl.betstream.bet.application.port.in.PlaceBet.PlacementResult;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.Match;
import pl.betstream.bet.domain.MatchClosedException;
import pl.betstream.bet.domain.MatchNotFoundException;
import pl.betstream.bet.domain.MatchResult;
import pl.betstream.bet.domain.MatchSnapshot;
import pl.betstream.bet.domain.MatchStatus;
import pl.betstream.bet.domain.Odds;
import pl.betstream.bet.domain.OddsChangedException;

class PlaceBetServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID OTHER_USER = UUID.randomUUID();
    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");
    private static final String KEY = "key-1";

    private final InMemoryRateLimiter rateLimiter = new InMemoryRateLimiter();
    private final InMemoryIdempotencyStore idempotency = new InMemoryIdempotencyStore();
    private final InMemoryMatchRepository matches = new InMemoryMatchRepository();
    private final InMemoryOddsCache oddsCache = new InMemoryOddsCache();
    private final InMemoryPlacedBets placedBets = new InMemoryPlacedBets();
    private final RecordingBetStatusNotifier notifier = new RecordingBetStatusNotifier();
    private final InMemoryBetMetrics metrics = new InMemoryBetMetrics();
    private final PlaceBetService service = new PlaceBetService(rateLimiter, idempotency, matches, oddsCache,
            placedBets, notifier, metrics, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void openMatchWithOdds() {
        saveMatch(MatchStatus.STARTED);
        setOdds("2.10", 17);
    }

    private void saveMatch(MatchStatus status) {
        matches.save(Match.from(new MatchSnapshot(MATCH_ID, "Lions", "Tigers", Instant.parse("2026-12-02T15:00:00Z"),
                status, status == MatchStatus.FINISHED ? MatchResult.HOME_WIN : null)));
    }

    private void setOdds(String home, long version) {
        oddsCache.saveIfNewer(new Odds(MATCH_ID, "1X2", new BigDecimal(home), new BigDecimal("3.40"),
                new BigDecimal("3.00"), version, NOW));
    }

    private static PlaceBetCommand command(UUID user, String key, String stake, String expectedOdds) {
        return new PlaceBetCommand(user, key, MATCH_ID, MatchResult.HOME_WIN, new BigDecimal(stake),
                new BigDecimal(expectedOdds));
    }

    private static PlaceBetCommand command(String stake, String expectedOdds) {
        return command(USER, KEY, stake, expectedOdds);
    }

    private void assertKeyFree() {
        assertThat(idempotency.entry(KEY)).isEmpty();
    }

    // --- Happy path ---

    @Test
    void storesOnePendingBetAndCompletesTheKey() {
        PlacementResult result = service.place(command("50", "2.10"));

        assertThat(result.status()).isEqualTo(BetStatus.PENDING);
        assertThat(result.betId()).isEqualTo(PlaceBetService.betId(KEY));
        assertThat(placedBets.count()).isEqualTo(1);
        Bet bet = placedBets.findById(result.betId()).orElseThrow();
        assertThat(bet.userId()).isEqualTo(USER);
        assertThat(bet.matchId()).isEqualTo(MATCH_ID);
        assertThat(bet.stake()).isEqualTo(new BigDecimal("50.00"));
        assertThat(bet.odds()).isEqualTo(new BigDecimal("2.10"));
        assertThat(bet.createdAt()).isEqualTo(NOW);
        assertThat(idempotency.entry(KEY)).hasValueSatisfying(e -> assertThat(e.result()).isEqualTo(result));
    }

    @Test
    void betIdIsDerivedFromTheKey() {
        assertThat(PlaceBetService.betId("abc")).isEqualTo(PlaceBetService.betId("abc"))
                .isNotEqualTo(PlaceBetService.betId("abd"));
        assertThat(PlaceBetService.betId("abc").version()).isEqualTo(3);
    }

    // --- Rate limit ---

    @Test
    void rateLimitedRequestStoresNothingAndClaimsNothing() {
        rateLimiter.limit = 0;

        assertThatThrownBy(() -> service.place(command("50", "2.10"))).isInstanceOf(RateLimitedException.class);
        assertThat(placedBets.count()).isZero();
        assertKeyFree();
    }

    @Test
    void replaysCountAgainstTheLimit() {
        rateLimiter.limit = 1;
        service.place(command("50", "2.10"));

        assertThatThrownBy(() -> service.place(command("50", "2.10"))).isInstanceOf(RateLimitedException.class);
    }

    // --- Idempotency ---

    @Test
    void replayReturnsOriginalResultWithoutStoringAgain() {
        PlacementResult first = service.place(command("50", "2.10"));

        PlacementResult second = service.place(command("50", "2.10"));

        assertThat(second).isEqualTo(first);
        assertThat(placedBets.count()).isEqualTo(1);
        assertThat(placedBets.adds).isEqualTo(1);
    }

    @Test
    void replayAfterOddsChangedReturnsOriginal() {
        PlacementResult first = service.place(command("50", "2.10"));
        setOdds("2.30", 18);

        assertThat(service.place(command("50", "2.10"))).isEqualTo(first);
    }

    @Test
    void fingerprintIgnoresScale() {
        PlacementResult first = service.place(command("50", "2.1"));

        assertThat(service.place(command("50.00", "2.10"))).isEqualTo(first);
        assertThat(PlaceBetService.fingerprint(command("50", "2.1")))
                .isEqualTo(PlaceBetService.fingerprint(command("50.000", "2.10")))
                .hasSize(64);
    }

    @Test
    void fingerprintDiffersPerUserAndBody() {
        String base = PlaceBetService.fingerprint(command("50", "2.10"));

        assertThat(PlaceBetService.fingerprint(command(OTHER_USER, KEY, "50", "2.10"))).isNotEqualTo(base);
        assertThat(PlaceBetService.fingerprint(command("60", "2.10"))).isNotEqualTo(base);
        assertThat(PlaceBetService.fingerprint(command("50", "2.30"))).isNotEqualTo(base);
    }

    @Test
    void requestInProgressIsRefused() {
        idempotency.claim(KEY, PlaceBetService.fingerprint(command("50", "2.10")));

        assertThatThrownBy(() -> service.place(command("50", "2.10")))
                .isInstanceOf(RequestInProgressException.class);
        assertThat(placedBets.count()).isZero();
        assertThat(idempotency.entry(KEY)).as("the other request's claim is kept").isPresent();
    }

    @Test
    void sameKeyWithDifferentStakeIsRefused() {
        service.place(command("50", "2.10"));

        assertThatThrownBy(() -> service.place(command("60", "2.10")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(placedBets.count()).isEqualTo(1);
    }

    @Test
    void sameKeyFromAnotherUserIsRefused() {
        service.place(command("50", "2.10"));

        assertThatThrownBy(() -> service.place(command(OTHER_USER, KEY, "50", "2.10")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(placedBets.count()).isEqualTo(1);
    }

    // --- Refusals release the key ---

    @Test
    void oddsChangedReleasesKeySoRetryWithNewOddsSucceeds() {
        setOdds("2.30", 18);

        assertThatThrownBy(() -> service.place(command("50", "2.10")))
                .isInstanceOfSatisfying(OddsChangedException.class,
                        e -> assertThat(e.currentOdds()).hasValueSatisfying(o -> assertThat(o.version()).isEqualTo(18)));
        assertKeyFree();

        assertThat(service.place(command("50", "2.30")).status()).isEqualTo(BetStatus.PENDING);
        assertThat(placedBets.count()).isEqualTo(1);
    }

    @Test
    void finishedMatchReleasesKey() {
        saveMatch(MatchStatus.FINISHED);

        assertThatThrownBy(() -> service.place(command("50", "2.10"))).isInstanceOf(MatchClosedException.class);
        assertThat(placedBets.count()).isZero();
        assertKeyFree();
    }

    @Test
    void unknownMatchReleasesKey() {
        PlaceBetCommand unknown = new PlaceBetCommand(USER, KEY, UUID.randomUUID(), MatchResult.HOME_WIN,
                new BigDecimal("50"), new BigDecimal("2.10"));

        assertThatThrownBy(() -> service.place(unknown)).isInstanceOf(MatchNotFoundException.class);
        assertKeyFree();
    }

    @Test
    void noOddsReleasesKey() {
        UUID created = UUID.randomUUID();
        matches.save(Match.from(new MatchSnapshot(created, "A", "B", NOW, MatchStatus.CREATED, null)));
        PlaceBetCommand noOdds = new PlaceBetCommand(USER, KEY, created, MatchResult.DRAW, new BigDecimal("50"),
                new BigDecimal("3.40"));

        assertThatThrownBy(() -> service.place(noOdds))
                .isInstanceOfSatisfying(OddsChangedException.class, e -> assertThat(e.currentOdds()).isEmpty());
        assertKeyFree();
    }

    @Test
    void invalidStakeReleasesKey() {
        assertThatThrownBy(() -> service.place(command("10.005", "2.10")))
                .isInstanceOf(IllegalArgumentException.class);
        assertKeyFree();
    }

    @Test
    void storeFailureReleasesKeySoRetrySucceeds() {
        placedBets.failure = new IllegalStateException("database down");

        assertThatThrownBy(() -> service.place(command("50", "2.10"))).hasMessage("database down");
        assertThat(placedBets.count()).isZero();
        assertKeyFree();

        placedBets.failure = null;
        assertThat(service.place(command("50", "2.10")).betId()).isEqualTo(PlaceBetService.betId(KEY));
    }

    @Test
    void releaseFailureKeepsTheOriginalError() {
        placedBets.failure = new IllegalStateException("database down");
        InMemoryIdempotencyStore failingRelease = new InMemoryIdempotencyStore() {
            @Override
            public synchronized void release(String key, String fingerprint) {
                throw new ServiceUnavailableException("redis down", null);
            }
        };
        PlaceBetService withFailingRelease = new PlaceBetService(rateLimiter, failingRelease, matches, oddsCache,
                placedBets, notifier, metrics, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> withFailingRelease.place(command("50", "2.10")))
                .hasMessage("database down")
                .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));
    }

    @Test
    void unavailableIdempotencyStoreStoresNothing() {
        idempotency.claimFailure = new ServiceUnavailableException("redis down", null);

        assertThatThrownBy(() -> service.place(command("50", "2.10")))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThat(placedBets.count()).isZero();
    }

    @Test
    void unavailableRateLimiterStoresNothing() {
        rateLimiter.failure = new ServiceUnavailableException("redis down", null);

        assertThatThrownBy(() -> service.place(command("50", "2.10")))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThat(placedBets.count()).isZero();
        assertKeyFree();
    }

    // --- Duplicate bet id backstop (key lost from the store) ---

    @Test
    void lostKeyReplaysTheStoredBet() {
        PlacementResult first = service.place(command("50", "2.10"));
        idempotency.forget(KEY);

        PlacementResult retry = service.place(command("50", "2.10"));

        assertThat(retry).isEqualTo(first);
        assertThat(placedBets.count()).isEqualTo(1);
        assertThat(idempotency.entry(KEY)).hasValueSatisfying(e -> assertThat(e.result()).isEqualTo(first));
    }

    @Test
    void lostKeyReusedForADifferentBetIsRefused() {
        service.place(command("50", "2.10"));
        idempotency.forget(KEY);

        assertThatThrownBy(() -> service.place(command("60", "2.10")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(placedBets.count()).isEqualTo(1);
        assertKeyFree();
    }

    // --- Live status notifications ---

    @Test
    void newBetIsAnnouncedOnce() {
        PlacementResult result = service.place(command("50", "2.10"));

        assertThat(notifier.bets()).singleElement().satisfies(bet -> {
            assertThat(bet.id()).isEqualTo(result.betId());
            assertThat(bet.status()).isEqualTo(BetStatus.PENDING);
        });
    }

    @Test
    void replayIsNotAnnounced() {
        service.place(command("50", "2.10"));

        service.place(command("50", "2.10"));

        assertThat(notifier.notifications()).hasSize(1);
    }

    @Test
    void replayAfterLostKeyIsNotAnnounced() {
        service.place(command("50", "2.10"));
        idempotency.forget(KEY);

        service.place(command("50", "2.10"));

        assertThat(notifier.notifications()).hasSize(1);
    }

    @Test
    void refusedBetIsNotAnnounced() {
        assertThatThrownBy(() -> service.place(command("50", "2.30"))).isInstanceOf(OddsChangedException.class);

        assertThat(notifier.notifications()).isEmpty();
    }

    @Test
    void failingNotifierNeverFailsThePlacement() {
        notifier.failure = new IllegalStateException("stream broken");

        PlacementResult result = service.place(command("50", "2.10"));

        assertThat(result.status()).isEqualTo(BetStatus.PENDING);
        assertThat(placedBets.count()).isEqualTo(1);
        assertThat(idempotency.entry(KEY)).hasValueSatisfying(e -> assertThat(e.result()).isEqualTo(result));
    }

    // --- Metrics (Stage 7, service-metrics "Bets placed counted") ---

    @Test
    void newBetIsCountedOnce() {
        service.place(command("50", "2.10"));

        assertThat(metrics.placed).isEqualTo(1);
    }

    @Test
    void replaysAreNotCounted() {
        service.place(command("50", "2.10"));
        service.place(command("50", "2.10"));
        idempotency.forget(KEY);
        service.place(command("50", "2.10"));

        assertThat(metrics.placed).isEqualTo(1);
    }

    @Test
    void refusedRequestsAreNotCounted() {
        assertThatThrownBy(() -> service.place(command(USER, "k-odds", "50", "2.30")))
                .isInstanceOf(OddsChangedException.class);
        placedBets.failure = new IllegalStateException("database down");
        assertThatThrownBy(() -> service.place(command(USER, "k-db", "50", "2.10")))
                .isInstanceOf(IllegalStateException.class);
        placedBets.failure = null;
        idempotency.claimFailure = new ServiceUnavailableException("redis down", null);
        assertThatThrownBy(() -> service.place(command(USER, "k-redis", "50", "2.10")))
                .isInstanceOf(ServiceUnavailableException.class);
        idempotency.claimFailure = null;
        rateLimiter.limit = 0;
        assertThatThrownBy(() -> service.place(command(USER, "k-limit", "50", "2.10")))
                .isInstanceOf(RateLimitedException.class);

        assertThat(metrics.placed).isZero();
    }

    @Test
    void lostKeyReusedForADifferentBetIsNotCounted() {
        service.place(command("50", "2.10"));
        idempotency.forget(KEY);

        assertThatThrownBy(() -> service.place(command("60", "2.10")))
                .isInstanceOf(IdempotencyKeyReusedException.class);

        assertThat(metrics.placed).isEqualTo(1);
    }
}
