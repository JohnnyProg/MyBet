package pl.betstream.wallet.adapters.outbound.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.redis.DataRedisTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import pl.betstream.wallet.TestcontainersConfiguration;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.application.port.out.IdempotencyStore.ClaimResult;
import pl.betstream.wallet.application.port.out.IdempotencyStore.Claimed;
import pl.betstream.wallet.application.port.out.IdempotencyStore.Completed;
import pl.betstream.wallet.application.port.out.IdempotencyStore.InProgress;
import pl.betstream.wallet.application.port.out.IdempotencyStore.Mismatch;
import pl.betstream.wallet.config.WalletProperties;

/** SET NX / SET XX / Lua compare-and-delete against real Redis, under the {@code idem:wallet:} prefix. */
@DataRedisTest
@Import(TestcontainersConfiguration.Redis.class)
class RedisIdempotencyStoreIT {

    private static final String FP = "a".repeat(64);
    private static final String OTHER_FP = "b".repeat(64);

    @Autowired
    private StringRedisTemplate redis;

    private final String key = UUID.randomUUID().toString();
    private final DepositResult result = new DepositResult(UUID.fromString("5b0f9c1e-8f0a-4d6c-9a43-2f6f1d1b7e01"),
            UUID.fromString("2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b"), new BigDecimal("100.00"),
            Instant.parse("2026-12-03T12:00:00.123456Z"));

    private RedisIdempotencyStore store() {
        return new RedisIdempotencyStore(redis, new WalletProperties(
                new WalletProperties.Idempotency(Duration.ofHours(24), Duration.ofSeconds(30)), null));
    }

    private String stored() {
        return redis.opsForValue().get("idem:wallet:" + key);
    }

    @Test
    void claimCompleteReplay() {
        RedisIdempotencyStore store = store();

        assertThat(store.claim(key, FP)).isInstanceOf(Claimed.class);
        assertThat(stored()).isEqualTo("{\"state\":\"IN_PROGRESS\",\"fingerprint\":\"" + FP + "\"}");
        assertThat(redis.hasKey("idem:" + key)).as("bet-service's key family is not used").isFalse();

        store.complete(key, FP, result);

        assertThat(stored()).isEqualTo("{\"state\":\"DONE\",\"fingerprint\":\"" + FP + "\",\"depositId\":\""
                + result.depositId() + "\",\"userId\":\"" + result.userId()
                + "\",\"amount\":100.00,\"createdAt\":\"2026-12-03T12:00:00.123456Z\"}");
        ClaimResult replay = store.claim(key, FP);
        assertThat(replay).isEqualTo(new Completed(result));
        assertThat(((Completed) replay).result().amount().scale()).isEqualTo(2);
    }

    @Test
    void claimedKeyIsInProgressForTheSameRequest() {
        RedisIdempotencyStore store = store();
        store.claim(key, FP);

        assertThat(store.claim(key, FP)).isInstanceOf(InProgress.class);
    }

    @Test
    void otherRequestWithTheKeyIsAMismatch() {
        RedisIdempotencyStore store = store();
        store.claim(key, FP);
        assertThat(store.claim(key, OTHER_FP)).isInstanceOf(Mismatch.class);

        store.complete(key, FP, result);
        assertThat(store.claim(key, OTHER_FP)).isInstanceOf(Mismatch.class);
    }

    @Test
    void releaseFreesOurClaim() {
        RedisIdempotencyStore store = store();
        store.claim(key, FP);

        store.release(key, FP);

        assertThat(stored()).isNull();
        assertThat(store.claim(key, FP)).isInstanceOf(Claimed.class);
    }

    @Test
    void releaseNeverDeletesAnotherRequestsClaim() {
        RedisIdempotencyStore store = store();
        store.claim(key, OTHER_FP);

        store.release(key, FP);

        assertThat(stored()).contains(OTHER_FP);
    }

    @Test
    void releaseNeverDeletesACompletedResult() {
        RedisIdempotencyStore store = store();
        store.claim(key, FP);
        store.complete(key, FP, result);

        store.release(key, FP);

        assertThat(store.claim(key, FP)).isEqualTo(new Completed(result));
    }

    @Test
    void ttlsAreSet() {
        RedisIdempotencyStore store = store();
        store.claim(key, FP);
        assertThat(redis.getExpire("idem:wallet:" + key)).isBetween(25L, 30L);

        store.complete(key, FP, result);
        assertThat(redis.getExpire("idem:wallet:" + key)).isBetween(Duration.ofHours(24).toSeconds() - 5,
                Duration.ofHours(24).toSeconds());
    }

    @Test
    void completeAfterTheClaimExpiredStoresNothing() {
        store().complete(key, FP, result);

        assertThat(stored()).isNull();
    }

    @Test
    void concurrentClaimsYieldExactlyOneClaimed() throws Exception {
        RedisIdempotencyStore store = store();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        List<ClaimResult> outcomes = new ArrayList<>();
        try {
            List<Future<ClaimResult>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return store.claim(key, FP);
                }));
            }
            start.countDown();
            for (Future<ClaimResult> future : futures) {
                outcomes.add(future.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(outcomes).filteredOn(Claimed.class::isInstance).hasSize(1);
        assertThat(outcomes).filteredOn(InProgress.class::isInstance).hasSize(19);
    }
}
