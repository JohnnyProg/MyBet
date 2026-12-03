package pl.betstream.bet.adapters.inbound.web.stream;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;
import pl.betstream.bet.adapters.inbound.web.BetResponse;
import pl.betstream.bet.application.port.out.BetStatusNotifier;
import pl.betstream.bet.config.StreamProperties;
import pl.betstream.bet.domain.Bet;

/**
 * Pushes bet status changes to the clients of {@code GET /bets/stream} as Server-Sent Events
 * (design D11): event {@code bet-status}, id = bet id, data = the bet as {@link BetResponse} JSON.
 *
 * <p>Sends never run on the caller's thread: {@link #statusChanged} hands the event to a single
 * thread with a bounded queue and returns at once; when the queue is full the event is dropped and
 * logged. So a slow or broken client never delays or fails a Kafka consumer or {@code POST /bets},
 * and nothing is ever thrown to the caller. A client is forgotten when its stream completes, times
 * out or fails to send. Subscribers are kept per instance (no cross-instance fan-out).
 *
 * <p>Implements an outbound port but lives with the web adapter, as part of the HTTP delivery.
 */
@Component
public class SseBetStatusBroadcaster implements BetStatusNotifier {

    private static final Logger log = LoggerFactory.getLogger(SseBetStatusBroadcaster.class);

    static final String EVENT_NAME = "bet-status";
    static final String HEARTBEAT_COMMENT = "keep-alive";
    static final String CONNECTED_COMMENT = "connected";

    /** A connected client, optionally interested in one user's bets only. */
    record Subscriber(SseEmitter emitter, Optional<UUID> userId) {

        boolean wants(Bet bet) {
            return userId.map(bet.userId()::equals).orElse(true);
        }
    }

    private final List<Subscriber> subscribers = new CopyOnWriteArrayList<>();
    private final ExecutorService dispatcher;
    private final long timeoutMs;
    private final AtomicLong dropped = new AtomicLong();

    public SseBetStatusBroadcaster(StreamProperties properties) {
        this.timeoutMs = properties.timeout().toMillis();
        this.dispatcher = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(properties.queueSize()), runnable -> {
                    Thread thread = new Thread(runnable, "bet-stream-dispatcher");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * A new stream for all bets, or for one user's bets. It starts with a {@code :connected}
     * comment: Spring commits the response (status 200 and {@code text/event-stream}) only on the
     * first write, and clients should not wait for the first bet event to see the stream open.
     */
    public SseEmitter subscribe(Optional<UUID> userId) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        try {
            // Not yet attached to the response: Spring buffers it and writes it once the stream starts.
            emitter.send(SseEmitter.event().comment(CONNECTED_COMMENT));
        } catch (IOException e) {
            throw new IllegalStateException("could not open the bet stream", e);
        }
        return register(emitter, userId);
    }

    /** Registers an emitter and forgets it when it completes, times out or fails. */
    SseEmitter register(SseEmitter emitter, Optional<UUID> userId) {
        Subscriber subscriber = new Subscriber(emitter, userId);
        emitter.onCompletion(() -> subscribers.remove(subscriber));
        emitter.onTimeout(() -> {
            subscribers.remove(subscriber);
            emitter.complete();
        });
        emitter.onError(error -> subscribers.remove(subscriber));
        subscribers.add(subscriber);
        return emitter;
    }

    @Override
    public void statusChanged(Bet bet) {
        try {
            BetResponse data = BetResponse.from(bet);
            dispatch(() -> {
                for (Subscriber subscriber : subscribers) {
                    if (subscriber.wants(bet)) {
                        send(subscriber, SseEmitter.event().name(EVENT_NAME).id(bet.id().toString())
                                .data(data, MediaType.APPLICATION_JSON));
                    }
                }
            }, "status of bet " + bet.id());
        } catch (RuntimeException e) {
            log.warn("Could not queue the status of bet {} for live clients: {}", bet.id(), e.toString());
        }
    }

    /** Keeps idle connections open through proxies with an SSE comment. */
    @Scheduled(fixedRateString = "${betstream.stream.heartbeat:15s}")
    public void heartbeat() {
        if (subscribers.isEmpty()) {
            return;
        }
        dispatch(() -> subscribers.forEach(subscriber ->
                send(subscriber, SseEmitter.event().comment(HEARTBEAT_COMMENT))), "heartbeat");
    }

    private void dispatch(Runnable task, String what) {
        try {
            dispatcher.execute(task);
        } catch (RejectedExecutionException e) {
            long total = dropped.incrementAndGet();
            log.warn("Bet stream queue full or closed: dropping {} ({} dropped so far)", what, total);
        }
    }

    private void send(Subscriber subscriber, SseEventBuilder event) {
        try {
            subscriber.emitter().send(event);
        } catch (IOException | RuntimeException e) {
            // The client went away; forget it. completeWithError lets the container clean up.
            subscribers.remove(subscriber);
            log.debug("Dropping a bet stream client: {}", e.toString());
            try {
                subscriber.emitter().completeWithError(e);
            } catch (RuntimeException ignored) {
                // already completed
            }
        }
    }

    int subscriberCount() {
        return subscribers.size();
    }

    long droppedCount() {
        return dropped.get();
    }

    /**
     * Ends every open stream as soon as the application starts shutting down. Open streams are
     * active requests, so without this Tomcat's graceful shutdown would wait for them until its
     * timeout (30 s) on every stop. Clients reconnect to another or the restarted instance.
     */
    @EventListener(ContextClosedEvent.class)
    public void closeStreams() {
        subscribers.forEach(subscriber -> {
            subscribers.remove(subscriber);
            try {
                subscriber.emitter().complete();
            } catch (RuntimeException ignored) {
                // already completed
            }
        });
    }

    @PreDestroy
    void shutdown() {
        dispatcher.shutdownNow();
        closeStreams();
    }
}
