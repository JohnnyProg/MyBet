package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.RejectionReasons;
import pl.betstream.events.Topics;
import pl.betstream.events.WalletFundsRejectedEvent;
import pl.betstream.events.WalletFundsReservedEvent;

/**
 * bet-service's business metrics as scraped from {@code /actuator/prometheus} (service-metrics spec,
 * Stage 7). Same configuration as {@link PrometheusEndpointIT}, so the context (and its containers) is
 * shared; values are therefore compared before and after each scenario.
 */
@SpringBootTest(properties = "management.otlp.tracing.export.enabled=false")
@AutoConfigureMockMvc
@AutoConfigureObservability
@Import(TestcontainersConfiguration.class)
class BetMetricsIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Test
    void businessMetersArePresentFromTheStart() throws Exception {
        String scrape = scrape();

        assertThat(scrape).contains("betstream_bets_placed_total{", "betstream_bets_accepted_total{",
                "betstream_bets_rejected_total{application=\"bet-service\",reason=\"INSUFFICIENT_FUNDS\"}",
                "betstream_bets_rejected_total{application=\"bet-service\",reason=\"WALLET_NOT_FOUND\"}",
                "betstream_bets_decision_seconds_count{application=\"bet-service\",outcome=\"accepted\"}",
                "betstream_bets_decision_seconds_bucket{");
    }

    @Test
    void placementIsCountedOnceAndReplaysAreNot() throws Exception {
        UUID matchId = openMatch();
        double before = value("betstream_bets_placed_total");
        String key = UUID.randomUUID().toString();
        UUID user = UUID.randomUUID();

        placeBet(user, matchId, key);
        placeBet(user, matchId, key);

        assertThat(value("betstream_bets_placed_total")).isEqualTo(before + 1);
    }

    @Test
    void acceptedBetIsCountedOnceEvenWhenItsEventIsRedelivered() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, matchId, UUID.randomUUID().toString());
        double accepted = value("betstream_bets_accepted_total");
        double timed = value("betstream_bets_decision_seconds_count", "outcome=\"accepted\"");
        String reserved = EventJson.write(new WalletFundsReservedEvent(UUID.randomUUID(), betId, user,
                new BigDecimal("50.00"), Instant.now()));

        kafka.send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), reserved).get();
        kafka.send(Topics.WALLET_FUNDS_RESERVED, betId.toString(), reserved).get();

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(betStatus(betId)).isEqualTo("ACCEPTED"));
        await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(value("betstream_bets_accepted_total")).isEqualTo(accepted + 1);
            assertThat(value("betstream_bets_decision_seconds_count", "outcome=\"accepted\""))
                    .isEqualTo(timed + 1);
        });
    }

    @Test
    void rejectedBetIsCountedPerReason() throws Exception {
        UUID matchId = openMatch();
        UUID user = UUID.randomUUID();
        UUID betId = placeBet(user, matchId, UUID.randomUUID().toString());
        double before = value("betstream_bets_rejected_total", "reason=\"INSUFFICIENT_FUNDS\"");

        kafka.send(Topics.WALLET_FUNDS_REJECTED, betId.toString(), EventJson.write(new WalletFundsRejectedEvent(
                UUID.randomUUID(), betId, user, new BigDecimal("50.00"), RejectionReasons.INSUFFICIENT_FUNDS,
                Instant.now()))).get();

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(
                value("betstream_bets_rejected_total", "reason=\"INSUFFICIENT_FUNDS\"")).isEqualTo(before + 1));
    }

    // --- fixtures ---

    private UUID openMatch() throws Exception {
        UUID matchId = UUID.randomUUID();
        kafka.send(Topics.MATCH_EVENTS, matchId.toString(), EventJson.write(new MatchEvent(UUID.randomUUID(),
                matchId, MatchEventType.STARTED, "Lions", "Tigers", Instant.parse("2026-12-03T15:00:00Z"), null,
                Instant.now()))).get();
        kafka.send(Topics.ODDS_UPDATED, matchId.toString(), EventJson.write(new OddsUpdatedEvent(UUID.randomUUID(),
                matchId, "1X2", Map.of("1", new BigDecimal("2.10"), "X", new BigDecimal("3.40"),
                        "2", new BigDecimal("3.00")), 1, Instant.now()))).get();
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(status().isOk()));
        await().atMost(TIMEOUT).untilAsserted(() -> mvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("STARTED")));
        return matchId;
    }

    private UUID placeBet(UUID user, UUID matchId, String idempotencyKey) throws Exception {
        String body = mvc.perform(post("/bets")
                        .header("X-User-Id", user.toString())
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"matchId":"%s","selection":"1","stake":50,"expectedOdds":2.10}""".formatted(matchId)))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.betId"));
    }

    private String betStatus(UUID betId) throws Exception {
        return JsonPath.read(mvc.perform(get("/bets/{id}", betId)).andReturn().getResponse().getContentAsString(),
                "$.status");
    }

    private String scrape() throws Exception {
        return mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** The value of the one series of {@code name} whose labels contain {@code label} (e.g. {@code reason="X"}). */
    private double value(String name, String label) throws Exception {
        Matcher series = Pattern.compile("(?m)^" + Pattern.quote(name) + "\\{([^}]*)\\} (\\S+)$").matcher(scrape());
        while (series.find()) {
            if (label == null || series.group(1).contains(label)) {
                return Double.parseDouble(series.group(2));
            }
        }
        throw new AssertionError("no series " + name + (label == null ? "" : " with " + label));
    }

    private double value(String name) throws Exception {
        return value(name, null);
    }
}
