package pl.betstream.oddsfeed.adapters.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.core.KafkaProducerException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;

@ExtendWith(OutputCaptureExtension.class)
class KafkaEventPublisherTest {

    private static final UUID MATCH_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> template = mock(KafkaTemplate.class);
    private final KafkaEventPublisher publisher = new KafkaEventPublisher(template);

    private final MatchEvent matchEvent = new MatchEvent(UUID.randomUUID(), MATCH_ID, MatchEventType.STARTED,
            "Home", "Away", NOW, null, NOW);
    private final OddsUpdatedEvent oddsEvent = new OddsUpdatedEvent(UUID.randomUUID(), MATCH_ID, "1X2",
            Map.of("1", new BigDecimal("2.10"), "X", new BigDecimal("3.40"), "2", new BigDecimal("3.00")), 7, NOW);

    @Test
    void matchEventGoesToMatchEventsKeyedByMatchId() {
        when(template.send(anyString(), anyString(), anyString())).thenReturn(new CompletableFuture<>());

        publisher.publish(matchEvent);

        verify(template).send("match.events", MATCH_ID.toString(), EventJson.write(matchEvent));
    }

    @Test
    void oddsEventGoesToOddsUpdatedKeyedByMatchId() {
        when(template.send(anyString(), anyString(), anyString())).thenReturn(new CompletableFuture<>());

        publisher.publish(oddsEvent);

        verify(template).send("odds.updated", MATCH_ID.toString(), EventJson.write(oddsEvent));
    }

    @Test
    void failedSendIsLoggedWithMatchIdAndType(CapturedOutput output) {
        CompletableFuture<SendResult<String, String>> failed = CompletableFuture.failedFuture(
                new KafkaProducerException(null, "Failed to send", new IllegalStateException("broker down")));
        when(template.send(anyString(), anyString(), anyString())).thenReturn(failed);

        publisher.publish(matchEvent);
        publisher.publish(oddsEvent);

        assertThat(output).contains("Failed to publish match event STARTED for match " + MATCH_ID);
        assertThat(output).contains("Failed to publish odds update v7 for match " + MATCH_ID);
        // The root cause is logged, not Spring's generic "Failed to send" wrapper.
        assertThat(output).contains("java.lang.IllegalStateException: broker down");
    }
}
