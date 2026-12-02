package pl.betstream.oddsfeed.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.oddsfeed.application.port.out.EventPublisher;

class SimulationServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-02T12:00:00Z");
    private static final Duration TICK = Duration.ofMillis(500);
    private static final SimulationSettings DEFAULTS = new SimulationSettings(
            5, Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofSeconds(3));

    private final RecordingPublisher publisher = new RecordingPublisher();
    private Instant now = T0;

    private SimulationService service(SimulationSettings settings) {
        return new SimulationService(publisher, settings, new Random(42));
    }

    private void runFor(SimulationService service, Duration duration) {
        Instant end = now.plus(duration);
        while (!now.isAfter(end)) {
            service.tick(now);
            now = now.plus(TICK);
        }
    }

    @Test
    void startupCreatesFiveMatchesEachFollowedByFirstOdds() {
        service(DEFAULTS).tick(T0);

        List<MatchEvent> created = publisher.matchEvents();
        assertThat(created).hasSize(5).allSatisfy(e -> {
            assertThat(e.type()).isEqualTo(MatchEventType.CREATED);
            assertThat(e.result()).isNull();
            assertThat(e.kickoffAt()).isEqualTo(T0.plusSeconds(30));
            assertThat(e.homeTeam()).isNotEqualTo(e.awayTeam());
        });
        assertThat(created).extracting(MatchEvent::matchId).doesNotHaveDuplicates();
        assertThat(publisher.oddsEvents()).hasSize(5)
                .allSatisfy(e -> assertThat(e.version()).isEqualTo(1));
    }

    @Test
    void createdIsPublishedBeforeFirstOddsOfEachMatch() {
        service(DEFAULTS).tick(T0);

        for (MatchEvent created : publisher.matchEvents()) {
            List<Object> ofMatch = publisher.eventsOf(created.matchId());
            assertThat(ofMatch.get(0)).isEqualTo(created);
            assertThat(ofMatch.get(1)).isInstanceOf(OddsUpdatedEvent.class);
        }
    }

    @Test
    void oddsArePublishedAtTheIntervalWithIncreasingVersions() {
        SimulationService service = service(DEFAULTS);
        runFor(service, Duration.ofSeconds(9));

        Map<UUID, List<OddsUpdatedEvent>> byMatch = publisher.oddsEvents().stream()
                .collect(Collectors.groupingBy(OddsUpdatedEvent::matchId));
        assertThat(byMatch).hasSize(5);
        byMatch.values().forEach(odds -> {
            assertThat(odds).extracting(OddsUpdatedEvent::version).containsExactly(1L, 2L, 3L, 4L);
            assertThat(odds).extracting(OddsUpdatedEvent::occurredAt)
                    .containsExactly(T0, T0.plusSeconds(3), T0.plusSeconds(6), T0.plusSeconds(9));
        });
    }

    @Test
    void oddsKeepChanging() {
        SimulationService service = service(DEFAULTS);
        runFor(service, Duration.ofSeconds(30));

        Map<UUID, List<OddsUpdatedEvent>> byMatch = publisher.oddsEvents().stream()
                .collect(Collectors.groupingBy(OddsUpdatedEvent::matchId));
        byMatch.values().forEach(odds ->
                assertThat(odds.stream().map(OddsUpdatedEvent::odds).distinct().count()).isGreaterThan(1));
    }

    @Test
    void fullLifecycleIsPublishedInOrderAndNoOddsFollowFinished() {
        SimulationService service = service(DEFAULTS);
        runFor(service, Duration.ofMinutes(4));

        List<UUID> finished = publisher.matchEvents().stream()
                .filter(e -> e.type() == MatchEventType.FINISHED).map(MatchEvent::matchId).toList();
        assertThat(finished).hasSizeGreaterThanOrEqualTo(5);

        for (UUID matchId : finished) {
            List<Object> events = publisher.eventsOf(matchId);
            assertThat(events.stream().filter(MatchEvent.class::isInstance).map(e -> ((MatchEvent) e).type()))
                    .containsExactly(MatchEventType.CREATED, MatchEventType.STARTED, MatchEventType.FINISHED);
            MatchEvent last = (MatchEvent) events.get(events.size() - 1);
            assertThat(last.type()).isEqualTo(MatchEventType.FINISHED);
            assertThat(last.result()).isIn("1", "X", "2");
            List<Long> versions = events.stream().filter(OddsUpdatedEvent.class::isInstance)
                    .map(e -> ((OddsUpdatedEvent) e).version()).toList();
            assertThat(versions).isSorted().doesNotHaveDuplicates().startsWith(1L);
        }
    }

    @Test
    void finishedMatchesAreReplaced() {
        SimulationService service = service(DEFAULTS);
        runFor(service, Duration.ofSeconds(151));

        long finished = publisher.matchEvents().stream().filter(e -> e.type() == MatchEventType.FINISHED).count();
        long created = publisher.matchEvents().stream().filter(e -> e.type() == MatchEventType.CREATED).count();
        assertThat(finished).isEqualTo(5);
        assertThat(created).isEqualTo(10);
        assertThat(service.runningMatches()).isEqualTo(5);
    }

    @Test
    void fastDemoSettingsFinishAMatchWithin30Seconds() {
        SimulationService service = service(new SimulationSettings(
                5, Duration.ofSeconds(5), Duration.ofSeconds(20), Duration.ofSeconds(1)));
        runFor(service, Duration.ofSeconds(30));

        assertThat(publisher.matchEvents()).anyMatch(e -> e.type() == MatchEventType.FINISHED);
    }

    @Test
    void publisherFailureDoesNotStopTheSimulation() {
        SimulationService service = service(DEFAULTS);
        publisher.failing = true;
        runFor(service, Duration.ofSeconds(10));
        assertThat(publisher.published).isEmpty();
        assertThat(publisher.attempts).isGreaterThan(10);

        publisher.failing = false;
        runFor(service, Duration.ofSeconds(140));

        // Matches created during the outage kept simulating: their first published odds are not v1,
        // and they still finish.
        List<UUID> createdDuringOutage = publisher.matchEvents().stream()
                .filter(e -> e.type() == MatchEventType.FINISHED).map(MatchEvent::matchId)
                .filter(id -> publisher.eventsOf(id).stream().noneMatch(
                        e -> e instanceof MatchEvent m && m.type() == MatchEventType.CREATED))
                .toList();
        assertThat(createdDuringOutage).hasSize(5);
        for (UUID matchId : createdDuringOutage) {
            OddsUpdatedEvent firstPublished = publisher.oddsEvents().stream()
                    .filter(e -> e.matchId().equals(matchId)).findFirst().orElseThrow();
            assertThat(firstPublished.version()).isGreaterThan(3);
        }
        // Their replacements, created after the outage, are published from CREATED on.
        assertThat(publisher.matchEvents()).filteredOn(e -> e.type() == MatchEventType.CREATED).hasSize(5);
    }

    private static final class RecordingPublisher implements EventPublisher {

        final List<Object> published = new ArrayList<>();
        boolean failing;
        int attempts;

        @Override
        public void publish(MatchEvent event) {
            record(event);
        }

        @Override
        public void publish(OddsUpdatedEvent event) {
            record(event);
        }

        private void record(Object event) {
            attempts++;
            if (failing) {
                throw new IllegalStateException("broker unavailable");
            }
            published.add(event);
        }

        List<MatchEvent> matchEvents() {
            return published.stream().filter(MatchEvent.class::isInstance).map(MatchEvent.class::cast).toList();
        }

        List<OddsUpdatedEvent> oddsEvents() {
            return published.stream().filter(OddsUpdatedEvent.class::isInstance)
                    .map(OddsUpdatedEvent.class::cast).toList();
        }

        List<Object> eventsOf(UUID matchId) {
            return published.stream().filter(e -> matchId.equals(e instanceof MatchEvent m ? m.matchId()
                    : ((OddsUpdatedEvent) e).matchId())).toList();
        }
    }
}
