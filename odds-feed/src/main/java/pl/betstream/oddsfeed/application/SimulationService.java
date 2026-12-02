package pl.betstream.oddsfeed.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.events.MatchEvent;
import pl.betstream.events.MatchEventType;
import pl.betstream.events.Markets;
import pl.betstream.events.OddsUpdatedEvent;
import pl.betstream.events.Selections;
import pl.betstream.oddsfeed.application.port.out.EventPublisher;
import pl.betstream.oddsfeed.domain.MatchResult;
import pl.betstream.oddsfeed.domain.MatchSchedule;
import pl.betstream.oddsfeed.domain.MatchStatus;
import pl.betstream.oddsfeed.domain.OddsQuote;
import pl.betstream.oddsfeed.domain.SimulatedMatch;
import pl.betstream.oddsfeed.domain.Teams;

/**
 * Runs the match simulation. Each {@link #tick(Instant)} moves every running match through its
 * lifecycle, publishes the odds that are due, drops finished matches and creates new ones until the
 * configured number of matches is running again.
 *
 * <p>Events of a match are published in generation order: {@code CREATED} before its first odds,
 * no odds after {@code FINISHED}. A failed publish is logged and does not stop the simulation.
 * Not thread-safe: call from a single thread.
 */
public class SimulationService {

    private static final Logger log = LoggerFactory.getLogger(SimulationService.class);

    private final EventPublisher publisher;
    private final SimulationSettings settings;
    private final RandomGenerator random;
    private final List<SimulatedMatch> matches = new ArrayList<>();

    public SimulationService(EventPublisher publisher, SimulationSettings settings, RandomGenerator random) {
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.random = Objects.requireNonNull(random, "random must not be null");
    }

    public void tick(Instant now) {
        Iterator<SimulatedMatch> running = matches.iterator();
        while (running.hasNext()) {
            SimulatedMatch match = running.next();
            Optional<MatchStatus> transition;
            while ((transition = match.advance(now)).isPresent()) {
                publish(matchEvent(match, transition.get(), now));
            }
            if (match.status() == MatchStatus.FINISHED) {
                running.remove();
            } else if (match.oddsDue(now)) {
                publish(oddsEvent(match, match.nextOdds(now), now));
            }
        }
        while (matches.size() < settings.matches()) {
            SimulatedMatch match = newMatch(now);
            matches.add(match);
            publish(matchEvent(match, MatchStatus.CREATED, now));
            publish(oddsEvent(match, match.nextOdds(now), now));
        }
    }

    /** Number of unfinished matches currently simulated. */
    public int runningMatches() {
        return matches.size();
    }

    private SimulatedMatch newMatch(Instant now) {
        List<String> teams = Teams.pickPair(random);
        MatchSchedule schedule = MatchSchedule.of(
                now, settings.preMatchDelay(), settings.matchDuration(), settings.oddsInterval());
        return SimulatedMatch.create(UUID.randomUUID(), teams.get(0), teams.get(1), now, schedule, random);
    }

    private void publish(MatchEvent event) {
        try {
            publisher.publish(event);
        } catch (RuntimeException e) {
            log.warn("Failed to publish match event {} for match {}: {}", event.type(), event.matchId(),
                    e.toString());
        }
    }

    private void publish(OddsUpdatedEvent event) {
        try {
            publisher.publish(event);
        } catch (RuntimeException e) {
            log.warn("Failed to publish odds update v{} for match {}: {}", event.version(), event.matchId(),
                    e.toString());
        }
    }

    private static MatchEvent matchEvent(SimulatedMatch match, MatchStatus status, Instant now) {
        return new MatchEvent(UUID.randomUUID(), match.id(), eventType(status), match.homeTeam(),
                match.awayTeam(), match.kickoffAt(), match.result().map(SimulationService::selection).orElse(null),
                now);
    }

    private static OddsUpdatedEvent oddsEvent(SimulatedMatch match, OddsQuote quote, Instant now) {
        Map<String, BigDecimal> odds = new LinkedHashMap<>();
        odds.put(Selections.HOME, quote.prices().home());
        odds.put(Selections.DRAW, quote.prices().draw());
        odds.put(Selections.AWAY, quote.prices().away());
        return new OddsUpdatedEvent(UUID.randomUUID(), match.id(), Markets.ONE_X_TWO, odds, quote.version(), now);
    }

    private static MatchEventType eventType(MatchStatus status) {
        return switch (status) {
            case CREATED -> MatchEventType.CREATED;
            case STARTED -> MatchEventType.STARTED;
            case FINISHED -> MatchEventType.FINISHED;
        };
    }

    private static String selection(MatchResult result) {
        return switch (result) {
            case HOME_WIN -> Selections.HOME;
            case DRAW -> Selections.DRAW;
            case AWAY_WIN -> Selections.AWAY;
        };
    }
}
