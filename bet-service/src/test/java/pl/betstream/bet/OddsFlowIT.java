package pl.betstream.bet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;

/** End to end: events published to Kafka become visible through the REST API. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class OddsFlowIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Instant KICKOFF = Instant.parse("2026-12-02T15:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    private RecordMetadata publish(String topic, UUID key, String payload) throws Exception {
        return kafka.send(topic, key.toString(), payload).get().getRecordMetadata();
    }

    private static OddsUpdatedEvent odds(UUID matchId, long version, String home) {
        return new OddsUpdatedEvent(UUID.randomUUID(), matchId, "1X2", Map.of("1", new BigDecimal(home),
                "X", new BigDecimal("3.40"), "2", new BigDecimal("3.00")), version, KICKOFF.plusSeconds(version));
    }

    private static MatchEvent matchEvent(UUID matchId, MatchEventType type, String result) {
        return new MatchEvent(UUID.randomUUID(), matchId, type, "Lions", "Tigers", KICKOFF, result, Instant.now());
    }

    /** Waits until group bet-service has committed past the given record, i.e. consumed it. */
    private void awaitConsumed(RecordMetadata record) {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        try (Admin admin = Admin.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers()))) {
            await().atMost(TIMEOUT).until(() -> {
                OffsetAndMetadata committed = admin.listConsumerGroupOffsets("bet-service")
                        .partitionsToOffsetAndMetadata().get().get(partition);
                return committed != null && committed.offset() > record.offset();
            });
        }
    }

    @Test
    void newestOddsWinOverLateOlderUpdate() throws Exception {
        UUID matchId = UUID.randomUUID();

        publish(Topics.ODDS_UPDATED, matchId, EventJson.write(odds(matchId, 3, "2.30")));
        RecordMetadata olderUpdate = publish(Topics.ODDS_UPDATED, matchId, EventJson.write(odds(matchId, 2, "2.20")));

        await().atMost(TIMEOUT).untilAsserted(() -> mockMvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3)));

        awaitConsumed(olderUpdate);
        mockMvc.perform(get("/matches/{id}/odds", matchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.odds['1']").value(2.30))
                .andExpect(jsonPath("$.updatedAt").value("2026-12-02T15:00:03Z"));
    }

    @Test
    void matchEventsBuildTheCatalog() throws Exception {
        UUID matchId = UUID.randomUUID();

        publish(Topics.MATCH_EVENTS, matchId, EventJson.write(matchEvent(matchId, MatchEventType.CREATED, null)));
        await().atMost(TIMEOUT).untilAsserted(() -> mockMvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("CREATED")));

        publish(Topics.MATCH_EVENTS, matchId, EventJson.write(matchEvent(matchId, MatchEventType.FINISHED, "2")));
        await().atMost(TIMEOUT).untilAsserted(() -> mockMvc.perform(get("/matches"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("FINISHED"))
                .andExpect(jsonPath("$[?(@.id == '%s')].result", matchId).value("2"))
                .andExpect(jsonPath("$[?(@.id == '%s')].homeTeam", matchId).value("Lions"))
                .andExpect(jsonPath("$[?(@.id == '%s')].kickoffAt", matchId).value("2026-12-02T15:00:00Z")));
    }

    @Test
    void malformedMessageIsDeadLetteredAndNextOneApplied(CapturedOutput output) throws Exception {
        UUID matchId = UUID.randomUUID();

        RecordMetadata malformed = publish(Topics.MATCH_EVENTS, matchId, "{this is not a match event");
        publish(Topics.MATCH_EVENTS, matchId, EventJson.write(matchEvent(matchId, MatchEventType.STARTED, null)));

        await().atMost(TIMEOUT).untilAsserted(() -> mockMvc.perform(get("/matches"))
                .andExpect(jsonPath("$[?(@.id == '%s')].status", matchId).value("STARTED")));
        assertThat(output).contains("Dead-lettering record %s-%d@%d".formatted(
                malformed.topic(), malformed.partition(), malformed.offset()));
        assertThat(DeadLetters.awaitKeyed(kafkaContainer.getBootstrapServers(), "match.events.DLT",
                matchId.toString(), TIMEOUT).value()).isEqualTo("{this is not a match event");
    }

    @Test
    void unknownMatchOddsAre404() throws Exception {
        mockMvc.perform(get("/matches/{id}/odds", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }
}
