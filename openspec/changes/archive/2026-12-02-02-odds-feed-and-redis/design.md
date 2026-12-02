# Design

## Context

Motivation and scope: see proposal.md. Requirements: `specs/event-contracts`, `specs/odds-feed`, `specs/match-catalog`, `specs/live-odds`, and the `build-system` delta.

Current state, from Stage 1:
- All four services are empty skeletons (web + actuator, hexagonal packages `domain` / `application` / `adapters.inbound` / `adapters.outbound`, an ArchUnit `ArchitectureTest`). `common-events` has no classes and a test that keeps Spring, JPA and Kafka off its classpath.
- The root `pom.xml` inherits `spring-boot-starter-parent` 3.5.16. That manages Spring Kafka 3.3.x, Flyway 11.7.x, Testcontainers 1.21.x and Jackson 2.21.x. Failsafe is configured for `*IT` tests.
- The Compose stack runs `apache/kafka:4.4.0` with automatic topic creation **disabled**, `postgres:17.12-alpine` with `bet_db` owned by role `bet`, and `redis:7.4.12-alpine`.

Constraints: hexagonal layering with a framework-free `domain` (CLAUDE.md invariant 1, enforced by ArchUnit); bet-service is the only user of `bet_db` (invariant 2); contracts first (invariant 3).

## Goals / Non-Goals

**Goals:**
- Contracts that later stages extend without breaking consumers.
- Every consumer is safe under redelivery and reordering, without `processed_events` yet.
- An odds read path that cannot accidentally touch the database.
- Fast unit tests without Docker; integration tests against real Kafka, PostgreSQL and Redis using the same image versions as Compose.

**Non-Goals:**
- Expiring odds or matches (Redis keys and `matches` rows are never deleted in this stage).
- Persisting simulator state: odds-feed's matches live in memory, and a restart starts new matches.
- DLT, outbox, `processed_events`, observability (Stages 3, 6 and 7).
- Pagination or filtering of `GET /matches`.

## Decisions

### D1. New contracts in `common-events` (defined and tested before any service code)

| Type | Fields | Topic | Key |
|---|---|---|---|
| `MatchEvent` (record) | `UUID eventId`, `UUID matchId`, `MatchEventType type`, `String homeTeam`, `String awayTeam`, `Instant kickoffAt`, `String result` (nullable), `Instant occurredAt` | `match.events` | `matchId` |
| `MatchEventType` (enum) | `CREATED`, `STARTED`, `FINISHED` | – | – |
| `OddsUpdatedEvent` (record) | `UUID eventId`, `UUID matchId`, `String market`, `Map<String, BigDecimal> odds`, `long version`, `Instant occurredAt` | `odds.updated` | `matchId` |
| `Topics` (constants) | `MATCH_EVENTS = "match.events"`, `ODDS_UPDATED = "odds.updated"` | – | – |
| `Selections` / `Markets` (constants) | `"1"`, `"X"`, `"2"`; `"1X2"` | – | – |
| `EventJson` | `String write(Object event)`, `<T> T read(String json, Class<T> type)`; throws unchecked `EventSerializationException` | – | – |

- **Validation in compact constructors:** non-null fields; result present only and always on `FINISHED` and one of `1`/`X`/`2`; market `1X2`; odds keys exactly `{1, X, 2}`; prices ≥ 1.01; version ≥ 1. Validation also runs during deserialization, so an invalid payload fails to read (event-contracts "Malformed payload").
- **Immutability and equality:** `odds` is copied into an unmodifiable map, and prices are normalised to scale 2. Without that, `2.1` and `2.10` would make round-tripped records unequal.
- **Event-carried state:** every `MatchEvent` carries the full match snapshot (teams, kickoff), so a consumer can create a match from any event (match-catalog "First event seen is not CREATED").
- **JSON:** `EventJson` wraps one preconfigured Jackson `ObjectMapper`:
  - `JavaTimeModule` with ISO-8601 strings, not timestamps;
  - `FAIL_ON_UNKNOWN_PROPERTIES=false` (tolerant reader);
  - `USE_BIG_DECIMAL_FOR_FLOATS=true` (no binary floating-point prices);
  - no type information in the payload.

  Records need no Jackson annotations.
- **Dependency:** `common-events` gains `jackson-databind` and `jackson-datatype-jsr310` (versions managed by the Boot BOM). Jackson is not Spring, JPA or Kafka, so `FrameworkFreeClasspathTest` and the build-system "framework-free" requirement still hold.
- *Alternatives:*
  - an `enum Selection { HOME("1"), … }` — needs Jackson annotations in the contract module for little gain;
  - Avro or Protobuf with a schema registry — adds infrastructure Stage 2 does not need, and is revisitable later because the wire format is behind `EventJson`.

### D2. Kafka serialization: plain strings plus `EventJson`
- Producers and consumers use `StringSerializer` / `StringDeserializer` for keys and values and call `EventJson` themselves.
- *Why:* the wire format lives in one place, the contract module, covered by its tests. Spring Kafka's `JsonSerializer` would add `__TypeId__` headers carrying Java class names, coupling consumers to producer classes (event-contracts "no type headers").
- Malformed JSON then surfaces inside the listener as `EventSerializationException`, which the error handler treats as not retryable (D8).

### D3. odds-feed structure

```
domain                 SimulatedMatch   id, teams, kickoffAt, status, oddsVersion, probabilities
                       OddsModel        random walk on implied probabilities -> prices
                       MatchSchedule    when STARTED / FINISHED / next odds are due
application            SimulationService.tick(Instant now) -> lifecycle + odds, via port EventPublisher
                       port out: EventPublisher { publish(MatchEvent), publish(OddsUpdatedEvent) }
adapters.inbound       SimulationScheduler  @Scheduled(fixedDelay = tick) -> tick(clock.instant())
adapters.outbound      KafkaEventPublisher  KafkaTemplate<String,String>, key = matchId
config                 SimulationProperties (@ConfigurationProperties "betstream.simulation"),
                       topic beans (NewTopic x2, 3 partitions, RF 1), Clock, RandomGenerator beans
```
- The domain has no Spring and no `common-events` types. The application maps domain state to contract records.
- **Time and randomness are injected** (`Clock`, `RandomGenerator`), so domain tests are deterministic: a fixed seed and a manually advanced clock.
- **Odds model:** start from random probabilities, for example home 0.45 / draw 0.28 / away 0.27. Each update applies a small random walk, clamps each probability to at least 0.02 and renormalises. Then price = 1 / (p × 1.05), with a 5% bookmaker margin, rounded to 2 decimals and floored at 1.01. The overround stays about 1.05, inside the spec's 1.0–1.15.
- **Version:** a per-match `long` counter incremented immediately before each odds event is built (odds-feed "Strictly increasing odds version").
- **Defaults** (`betstream.simulation.*`): `matches=5`, `pre-match-delay=30s`, `match-duration=120s`, `odds-interval=3s`, `tick=500ms`. A full lifecycle takes about 2.5 minutes.
- **Ordering:** a single scheduler thread produces all events in generation order. The producer keeps Kafka's defaults (`enable.idempotence=true`, `acks=all`, `max.in.flight≤5`), which preserve per-partition order across retries. Together with the `matchId` key this gives odds-feed "Ordered publishing per match".
- **Outages:** `max.block.ms=2000` stops a missing broker from blocking the scheduler thread for 60 seconds. `delivery.timeout.ms=30000` bounds retries. Failed sends are logged with `matchId` and event type from the send callback. The simulation keeps ticking and later sends succeed once the broker is back.
- **Topics:** `NewTopic` beans let Spring's `KafkaAdmin` create both topics at startup if missing, and leave existing ones untouched. The producer owns the topic definition. Three partitions make the key-ordering guarantee meaningful.
- **No outbox:** odds-feed has no database and no business write; its state is an in-memory simulation. CLAUDE.md invariant 4 (outbox) applies to business writes, so it does not apply here.

### D4. bet-service structure

```
domain                 Match          id, teams, kickoffAt, status, result; apply(MatchSnapshot) -> boolean changed
                       MatchStatus    CREATED < STARTED < FINISHED (ordinal order)
                       Odds           matchId, market, prices, version, updatedAt; supersedes(Long cachedVersion)
application            RecordMatchEventService   (port in RecordMatchEvent)   uses MatchRepository
                       UpdateOddsService         (port in UpdateOdds)         uses OddsCache
                       ListMatchesService        (port in ListMatches)        uses MatchRepository
                       GetOddsService            (port in GetOdds)            uses OddsCache ONLY
                       ports out: MatchRepository { findById, save, findAllOrderedByKickoff }
                                  OddsCache { boolean saveIfNewer(Odds); Optional<Odds> find(UUID) }
adapters.inbound       kafka: MatchEventsListener, OddsUpdatedListener (EventJson -> domain -> use case)
                       web:   MatchController, ApiExceptionHandler (ProblemDetail), response DTOs
adapters.outbound      persistence: MatchEntity, SpringDataMatchRepository, JpaMatchRepository (adapter)
                       redis: RedisOddsCache + odds-cas.lua
```
- Inbound adapters map contract records to domain objects, so `application` and `domain` never see `common-events` or Kafka types. Each piece is replaceable on its own.
- **Forward-only match state** lives in `Match.apply`. A status that is not higher than the current one returns `false` (no write), and the result is set only on `FINISHED`. This one rule makes duplicates, replays and stale events harmless.
- **Zero-DB odds read is structural:** `GetOddsService` depends only on `OddsCache`. A new ArchUnit rule says application classes for odds must not depend on `MatchRepository` or any persistence type. A web test also calls the endpoint with a `MatchRepository` mock that fails on any call (live-odds "Database unavailable").
- New ArchUnit rule: `application` must not depend on `adapters`. The existing domain rules stay.

### D5. Persistence: Spring Data JPA + Flyway in `bet_db`
- Migration `V1__create_matches.sql`:
  ```sql
  CREATE TABLE matches (
      id          uuid PRIMARY KEY,
      home_team   varchar(100) NOT NULL,
      away_team   varchar(100) NOT NULL,
      kickoff_at  timestamptz  NOT NULL,
      status      varchar(16)  NOT NULL CHECK (status IN ('CREATED','STARTED','FINISHED')),
      result      varchar(1)   CHECK (result IN ('1','X','2')),
      updated_at  timestamptz  NOT NULL,
      CONSTRAINT result_only_when_finished CHECK ((status = 'FINISHED') = (result IS NOT NULL))
  );
  CREATE INDEX matches_kickoff_idx ON matches (kickoff_at, id);
  ```
- `spring.jpa.hibernate.ddl-auto=validate` (Flyway owns the schema) and `spring.jpa.open-in-view=false`. Dependencies: `flyway-core` and `flyway-database-postgresql` (needed since Flyway 10), plus `postgresql`.
- The JPA entity lives in `adapters.outbound.persistence`, mapped to and from `domain.Match`. JPA annotations never enter `domain`.
- *Why JPA rather than plain JDBC:* Stage 3 adds `bets` with `@Version` optimistic locking (CLAUDE.md invariant 4), which JPA provides directly. Using it now avoids two persistence styles in one service.
- *Why Flyway over Liquibase:* plain SQL migrations, with constraints such as `CHECK (available >= 0)` later written exactly as reviewed. Less XML/YAML ceremony.
- The CHECK constraints repeat the domain rules as a safety net at the database level.

### D6. Redis odds cache: hash + Lua compare-and-set
- Key `odds:{matchId}` → hash fields `version`, `market`, `1`, `X`, `2`, `updatedAt` (ISO-8601). A hash is readable with `redis-cli HGETALL` and leaves room for more fields later.
- Script `odds-cas.lua`, run with `DefaultRedisScript<Long>` via `StringRedisTemplate`:
  ```lua
  local current = redis.call('HGET', KEYS[1], 'version')
  if current and tonumber(current) >= tonumber(ARGV[1]) then return 0 end
  redis.call('HSET', KEYS[1], 'version', ARGV[1], 'market', ARGV[2],
             '1', ARGV[3], 'X', ARGV[4], '2', ARGV[5], 'updatedAt', ARGV[6])
  return 1
  ```
  Redis runs scripts atomically, so check and write cannot interleave (live-odds "Atomic version check").
- The same rule exists in `domain.Odds.supersedes`, unit-tested and used by an in-memory `OddsCache` fake in application tests. The Lua script is tested against real Redis in `RedisOddsCacheIT`. The rule is three lines and both copies have tests, which is acceptable.
- *Alternatives:* `WATCH`/`MULTI` optimistic transactions — need client-side retry loops and more round trips; Redisson locks — an extra dependency and lock lifetimes for a single key compare.

### D7. Kafka consumers in bet-service
- Group `bet-service`, `auto-offset-reset=earliest` (match-catalog "late start"), `StringDeserializer`, listener concurrency 3 (one thread per partition).
- One partition per `matchId` means all events of a match are handled sequentially by one thread, so `MatchRepository` needs no locking for the same match.

### D8. Errors and idempotency without `processed_events`
- `DefaultErrorHandler` with `FixedBackOff(1s, 2 retries)`, then the record is logged with topic, partition and offset and skipped. `EventSerializationException` and validation errors are not retryable and are skipped at once (match-catalog "Faulty events do not block the topic"). Stage 6 replaces "log and skip" with a DLT.
- **Deliberate exception to CLAUDE.md invariant 4**, which says every consumer uses `processed_events`; the user scoped it to Stage 6. Redelivery is still safe because both handlers are idempotent by construction:
  - `odds.updated`: version compare-and-set — a replayed or reordered event never overwrites newer odds;
  - `match.events`: forward-only status — a replayed event is a no-op.

  Stage 6 adds `processed_events` for the handlers whose effects are not naturally idempotent (wallet, settlement). Whether these two need it then is decided there.

### D9. REST API and OpenAPI
- `springdoc-openapi-starter-webmvc-ui` 2.8.17 (the line for Spring Boot 3.5). It provides `/v3/api-docs` and `/swagger-ui.html`. Endpoint, response and 404/400 documentation come from `@Operation` / `@ApiResponse` on `MatchController`, which is an inbound adapter, so annotations stay out of the domain.
- DTOs: `MatchResponse(id, homeTeam, awayTeam, kickoffAt, status, result)` and `OddsResponse(matchId, market, odds{1,X,2}, version, updatedAt)`. Prices are JSON numbers.
- Errors: `spring.mvc.problemdetails.enabled=true`. A malformed UUID becomes `400 application/problem+json` through Spring's built-in type-mismatch handling. A domain `OddsNotFoundException` is mapped to 404 `ProblemDetail` in `ApiExceptionHandler`.

### D10. Tests

| Module | Unit tests (`*Test`, Surefire, no Docker) | Integration tests (`*IT`, Failsafe, Testcontainers) |
|---|---|---|
| common-events | validation, immutability, round trip, documented JSON sample, unknown field, malformed payload | – |
| odds-feed | version sequence, lifecycle order, no odds after finish, price bounds/overround, all results occur (seeded), replacement, publisher failure doesn't stop ticks | `OddsFeedKafkaIT`: Kafka with auto-create **disabled**, fast timings; topics created with 3 partitions; keys = `matchId`; per-match order. Doubles as the context-start test |
| bet-service | `Match.apply` rules, `Odds.supersedes`, application services with fakes, web tests (200/404/400, zero DB) | `RedisOddsCacheIT` (older/equal/newer, 50 concurrent writers), `MatchPersistenceIT` (Flyway + repository), `OddsFlowIT` (Kafka → Redis → `GET /matches/{id}/odds` with v3 then v2; `match.events` → `GET /matches`; malformed message skipped) |

- The shared `TestcontainersConfiguration` uses Spring Boot's `@ServiceConnection` with Compose's exact images: `apache/kafka:4.4.0` (Testcontainers `org.testcontainers.kafka.KafkaContainer`), `postgres:17.12-alpine` (database `bet_db`, user `bet`), and `redis:7.4.12-alpine` (a `GenericContainer` with `@ServiceConnection(name = "redis")`). Containers are started once per JVM and shared by IT classes.
- The existing `ApplicationContextTest` in odds-feed and bet-service is replaced by Testcontainers-backed ITs (build-system delta). wallet and settlement keep theirs unchanged.
- Async assertions use Awaitility (managed by the Boot BOM), never `Thread.sleep`.

### D11. Local run configuration
- `application.yml` defaults match the Compose defaults: Kafka `localhost:9092`, JDBC `jdbc:postgresql://localhost:5432/bet_db` with user/password `bet`/`bet`, Redis `localhost:6379`. Spring's standard environment variables override them, for example `SPRING_DATASOURCE_URL`.
- Health: Boot adds `db` and `redis` health indicators to bet-service automatically, so `/actuator/health` is `UP` only with the stack running (build-system delta). bet-service fails fast at startup if PostgreSQL is down, because Flyway runs on start.

## Risks / Trade-offs

- [Testcontainers + Docker Desktop on WSL may need extra settings] → the first IT task verifies it; if needed, `~/.testcontainers.properties` or `TESTCONTAINERS_HOST_OVERRIDE` is documented in the README.
- [CI gets slower: three images pulled per run, containers started] → containers are shared per JVM; images are small (alpine / apache); acceptable at this stage.
- [A lifecycle event lost while Kafka is down leaves a match stuck, e.g. never `FINISHED`] → logged per spec; accepted for a simulator. Stage 6 resilience work and later expiry can clean up.
- [An odds-feed restart orphans its in-memory matches: they stay `CREATED`/`STARTED` in the catalog] → accepted (non-goal); visible in `GET /matches`. Persisting simulator state is not worth it for demo data.
- [Redis keys and match rows grow forever] → a few matches per minute is negligible locally. TTL or expiry is a later concern.
- [The version rule exists twice, in Lua and in `Odds.supersedes`] → both tested; the Lua script is the authority in production.
- [Exception to invariant 4 (`processed_events`)] → documented in D8; handlers are idempotent by construction.
- [Kafka's per-partition ordering relies on odds-feed being the single producer per match] → true by design (one scheduler thread); it would need revisiting with multiple feed instances.

## Migration Plan

- Flyway creates `matches` on bet-service's first start against an existing `bet_db`. No change to the Compose stack is needed; `bet_db` and role `bet` already exist.
- odds-feed creates the topics on first start.
- Rollback: revert the commit; `docker compose down -v` clears topics, tables and keys.
