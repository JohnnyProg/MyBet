package pl.betstream.oddsfeed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import pl.betstream.events.EventJson;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Topics;

/**
 * odds-feed against a real broker configured like the Compose stack (automatic topic creation
 * disabled), with fast simulator timings. Also the application-context test of this module.
 */
@SpringBootTest(properties = {
        "betstream.simulation.matches=3",
        "betstream.simulation.pre-match-delay=2s",
        "betstream.simulation.match-duration=4s",
        "betstream.simulation.odds-interval=1s",
        "betstream.simulation.tick=100ms"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OddsFeedKafkaIT {

    @Autowired
    private KafkaContainer kafka;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void reportsHealthUp() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void createsBothTopicsWithThreePartitions() throws Exception {
        try (Admin admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
            Map<String, TopicDescription> topics = admin
                    .describeTopics(List.of(Topics.MATCH_EVENTS, Topics.ODDS_UPDATED)).allTopicNames().get();

            assertThat(topics.get(Topics.MATCH_EVENTS).partitions()).hasSize(3);
            assertThat(topics.get(Topics.ODDS_UPDATED).partitions()).hasSize(3);
        }
    }

    @Test
    void publishesKeyedAndOrderedEventsPerMatch() {
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = newConsumer(kafka.getBootstrapServers())) {
            consumer.subscribe(List.of(Topics.MATCH_EVENTS, Topics.ODDS_UPDATED));
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
                return finishedMatches(records).size() >= 3;
            });
        }

        // Every message key equals its payload's matchId.
        for (ConsumerRecord<String, String> record : records) {
            assertThat(record.key()).isEqualTo(matchIdOf(record).toString());
        }

        // Per match: all events on one partition of each topic, CREATED first, FINISHED last,
        // odds versions 1, 2, 3, ... in order. Records of one partition arrive in offset order.
        for (UUID matchId : finishedMatches(records)) {
            List<ConsumerRecord<String, String>> ofMatch = records.stream()
                    .filter(r -> r.key().equals(matchId.toString())).toList();

            List<ConsumerRecord<String, String>> lifecycle = ofMatch.stream()
                    .filter(r -> r.topic().equals(Topics.MATCH_EVENTS)).toList();
            assertThat(lifecycle).extracting(ConsumerRecord::partition).containsOnly(lifecycle.get(0).partition());
            assertThat(lifecycle).extracting(r -> EventJson.read(r.value(), MatchEvent.class).type())
                    .containsExactly(MatchEventType.CREATED, MatchEventType.STARTED, MatchEventType.FINISHED);

            List<ConsumerRecord<String, String>> odds = ofMatch.stream()
                    .filter(r -> r.topic().equals(Topics.ODDS_UPDATED)).toList();
            assertThat(odds).extracting(ConsumerRecord::partition).containsOnly(odds.get(0).partition());
            List<Long> versions = odds.stream()
                    .map(r -> EventJson.read(r.value(), OddsUpdatedEvent.class).version()).toList();
            assertThat(versions).hasSizeGreaterThan(2);
            for (int i = 0; i < versions.size(); i++) {
                assertThat(versions.get(i)).isEqualTo(i + 1L);
            }
        }
    }

    private static Set<UUID> finishedMatches(Collection<ConsumerRecord<String, String>> records) {
        return records.stream()
                .filter(r -> r.topic().equals(Topics.MATCH_EVENTS))
                .map(r -> EventJson.read(r.value(), MatchEvent.class))
                .filter(e -> e.type() == MatchEventType.FINISHED)
                .map(MatchEvent::matchId)
                .collect(Collectors.toSet());
    }

    private static UUID matchIdOf(ConsumerRecord<String, String> record) {
        return record.topic().equals(Topics.MATCH_EVENTS)
                ? EventJson.read(record.value(), MatchEvent.class).matchId()
                : EventJson.read(record.value(), OddsUpdatedEvent.class).matchId();
    }

    private static KafkaConsumer<String, String> newConsumer(String bootstrapServers) {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "odds-feed-it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
    }
}
