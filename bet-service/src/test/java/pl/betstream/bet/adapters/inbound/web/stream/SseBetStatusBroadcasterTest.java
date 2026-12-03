package pl.betstream.bet.adapters.inbound.web.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import pl.betstream.bet.adapters.inbound.web.BetResponse;
import pl.betstream.bet.config.StreamProperties;
import pl.betstream.bet.domain.Bet;
import pl.betstream.bet.domain.BetStatus;
import pl.betstream.bet.domain.MatchResult;

class SseBetStatusBroadcasterTest {

    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");

    private SseBetStatusBroadcaster broadcaster = broadcaster(1000);

    private static SseBetStatusBroadcaster broadcaster(int queueSize) {
        return new SseBetStatusBroadcaster(new StreamProperties(Duration.ofMinutes(1), Duration.ofSeconds(15), queueSize));
    }

    @AfterEach
    void shutdown() {
        broadcaster.shutdown();
    }

    private static Bet bet(UUID userId) {
        return Bet.restore(UUID.randomUUID(), userId, UUID.randomUUID(), MatchResult.HOME_WIN, new BigDecimal("50"),
                new BigDecimal("2.10"), BetStatus.PENDING, Optional.empty(), NOW);
    }

    /** Records what would be written to the client, or fails / blocks on send. */
    static class RecordingEmitter extends SseEmitter {

        final List<Object> data = new CopyOnWriteArrayList<>();
        final List<String> text = new CopyOnWriteArrayList<>();
        volatile IOException failure;
        volatile CountDownLatch block;
        Runnable completion;
        Runnable timeout;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (block != null) {
                try {
                    block.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failure != null) {
                throw failure;
            }
            for (DataWithMediaType part : builder.build()) {
                if (part.getData() instanceof String s) {
                    continue;
                }
                data.add(part.getData());
            }
            text.add(builder.build().stream().map(DataWithMediaType::getData).filter(String.class::isInstance)
                    .map(String.class::cast).collect(Collectors.joining()));
        }

        @Override
        public synchronized void onCompletion(Runnable callback) {
            completion = callback;
            super.onCompletion(callback);
        }

        @Override
        public synchronized void onTimeout(Runnable callback) {
            timeout = callback;
            super.onTimeout(callback);
        }
    }

    private RecordingEmitter subscribe(Optional<UUID> userId) {
        RecordingEmitter emitter = new RecordingEmitter();
        broadcaster.register(emitter, userId);
        return emitter;
    }

    // --- Events and filtering ---

    @Test
    void eventCarriesNameIdAndBetResponse() {
        RecordingEmitter all = subscribe(Optional.empty());
        Bet bet = bet(ALICE);

        broadcaster.statusChanged(bet);

        await().atMost(Duration.ofSeconds(5)).until(() -> all.data.size() == 1);
        assertThat(all.data).containsExactly(BetResponse.from(bet));
        assertThat(all.text.get(0)).contains("event:bet-status\n").contains("id:" + bet.id() + "\n");
    }

    @Test
    void userFilterOnlyDeliversThatUsersBets() {
        RecordingEmitter alice = subscribe(Optional.of(ALICE));
        RecordingEmitter everyone = subscribe(Optional.empty());
        Bet aliceBet = bet(ALICE);
        Bet bobBet = bet(BOB);

        broadcaster.statusChanged(bobBet);
        broadcaster.statusChanged(aliceBet);

        await().atMost(Duration.ofSeconds(5)).until(() -> everyone.data.size() == 2);
        assertThat(everyone.data).containsExactly(BetResponse.from(bobBet), BetResponse.from(aliceBet));
        assertThat(alice.data).containsExactly(BetResponse.from(aliceBet));
    }

    // --- Removal ---

    @Test
    void failingEmitterIsRemovedAndOthersStillReceive() {
        RecordingEmitter broken = subscribe(Optional.empty());
        broken.failure = new IOException("broken pipe");
        RecordingEmitter healthy = subscribe(Optional.empty());

        broadcaster.statusChanged(bet(ALICE));

        await().atMost(Duration.ofSeconds(5)).until(() -> broadcaster.subscriberCount() == 1);
        await().atMost(Duration.ofSeconds(5)).until(() -> healthy.data.size() == 1);

        broadcaster.statusChanged(bet(ALICE));
        await().atMost(Duration.ofSeconds(5)).until(() -> healthy.data.size() == 2);
        assertThat(broken.data).isEmpty();
    }

    @Test
    void completedOrTimedOutEmittersAreRemoved() {
        RecordingEmitter completed = subscribe(Optional.empty());
        RecordingEmitter timedOut = subscribe(Optional.empty());
        assertThat(broadcaster.subscriberCount()).isEqualTo(2);

        completed.completion.run();
        timedOut.timeout.run();

        assertThat(broadcaster.subscriberCount()).isZero();
    }

    // --- Overflow and caller isolation ---

    @Test
    void overflowDropsEventsWithoutThrowingOrBlocking() {
        broadcaster.shutdown();
        broadcaster = broadcaster(1);
        RecordingEmitter slow = subscribe(Optional.empty());
        CountDownLatch release = new CountDownLatch(1);
        slow.block = release;

        long start = System.nanoTime();
        assertThatCode(() -> {
            for (int i = 0; i < 10; i++) {
                broadcaster.statusChanged(bet(ALICE));
            }
        }).doesNotThrowAnyException();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));

        assertThat(broadcaster.droppedCount()).isGreaterThanOrEqualTo(8);
        release.countDown();
        await().atMost(Duration.ofSeconds(5)).until(() -> slow.data.size() == 10 - broadcaster.droppedCount());
    }

    @Test
    void statusChangedAfterShutdownDoesNotThrow() {
        broadcaster.shutdown();

        assertThatCode(() -> broadcaster.statusChanged(bet(ALICE))).doesNotThrowAnyException();
    }

    @Test
    void subscribeOpensTheStreamWithAConnectedComment() throws Exception {
        SseEmitter emitter = broadcaster.subscribe(Optional.of(ALICE));

        assertThat(emitter.getTimeout()).isEqualTo(Duration.ofMinutes(1).toMillis());
        assertThat(broadcaster.subscriberCount()).isEqualTo(1);
    }

    @Test
    void closingTheApplicationEndsEveryStream() {
        broadcaster.subscribe(Optional.empty());
        broadcaster.subscribe(Optional.of(ALICE));

        broadcaster.closeStreams();

        assertThat(broadcaster.subscriberCount()).isZero();
        assertThatCode(() -> broadcaster.statusChanged(bet(ALICE))).doesNotThrowAnyException();
    }

    // --- Heartbeat ---

    @Test
    void heartbeatSendsACommentToEverySubscriber() {
        RecordingEmitter alice = subscribe(Optional.of(ALICE));
        RecordingEmitter everyone = subscribe(Optional.empty());

        broadcaster.heartbeat();

        await().atMost(Duration.ofSeconds(5)).until(() -> alice.text.size() == 1 && everyone.text.size() == 1);
        assertThat(alice.text.get(0)).startsWith(":keep-alive\n").doesNotContain("data:", "event:");
        assertThat(everyone.text.get(0)).startsWith(":keep-alive\n").doesNotContain("data:", "event:");
        assertThat(alice.data).isEmpty();
    }

    @Test
    void heartbeatRemovesDeadClients() {
        RecordingEmitter dead = subscribe(Optional.empty());
        dead.failure = new IOException("gone");

        broadcaster.heartbeat();

        await().atMost(Duration.ofSeconds(5)).until(() -> broadcaster.subscriberCount() == 0);
    }
}
