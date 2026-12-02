# Tasks

## 1. Event contracts in `common-events` (contract first)

- [x] 1.1 Add `jackson-databind` and `jackson-datatype-jsr310` to `common-events/pom.xml` (design D1); verify `./mvnw -pl common-events verify` passes, including `FrameworkFreeClasspathTest`, and `dependency:tree -Dscope=runtime` shows no Spring/JPA/Kafka artifacts
- [x] 1.2 Add `MatchEventType` and `MatchEvent` (record, compact-constructor validation: non-null fields, result only and always on `FINISHED`, result ∈ {1,X,2}) plus `Selections` constants; verify `MatchEventTest` covers the event-contracts "Match lifecycle event" scenarios and passes
- [x] 1.3 Add `OddsUpdatedEvent` (market `1X2`, odds keys exactly {1,X,2}, prices ≥ 1.01 normalised to scale 2, version ≥ 1, unmodifiable copy of odds), `Markets` and `Topics` constants; verify `OddsUpdatedEventTest` covers "Odds update event" and "Events are immutable" and passes
- [x] 1.4 Add `EventJson` and `EventSerializationException` (design D1 mapper settings); verify `EventJsonTest` covers round trip for both events, the documented JSON sample, timestamps as strings, an unknown field ignored, and malformed/invalid payloads failing; `./mvnw -pl common-events verify` passes

## 2. odds-feed: domain and application

- [ ] 2.1 Add `domain.OddsModel` (random walk on probabilities, 5% margin, prices rounded to 2 decimals, ≥ 1.01; injected `RandomGenerator`); verify `OddsModelTest` (seeded) shows prices ≥ 1.01, overround within [1.0, 1.15] over 1,000 steps, and prices that change between steps
- [ ] 2.2 Add `domain.SimulatedMatch` and `domain.MatchSchedule` (lifecycle CREATED → STARTED → FINISHED driven by an `Instant`, random result, per-match odds version starting at 1); verify `SimulatedMatchTest` covers transition order, no skipping or going backwards, versions 1,2,3,4, independent versions per match, and that all three results occur over many seeded matches
- [ ] 2.3 Add `application.port.out.EventPublisher` and `application.SimulationService.tick(Instant)` mapping domain state to `MatchEvent` / `OddsUpdatedEvent`; verify `SimulationServiceTest` (fake publisher, manually advanced clock) covers 5 `CREATED` on start, `CREATED` before first odds, odds at the interval, none after `FINISHED`, replacement of finished matches, and continuing after a publisher failure

## 3. odds-feed: Kafka adapter and runtime

- [ ] 3.1 Add dependencies to `odds-feed/pom.xml` (`spring-kafka`; test: `spring-boot-testcontainers`, `testcontainers` `kafka` + `junit-jupiter`, `awaitility`), `SimulationProperties` (`betstream.simulation.*`, defaults from design D3) and `application.yml` (Kafka `localhost:9092`, String serializers, `max.block.ms=2000`, `delivery.timeout.ms=30000`); verify `./mvnw -pl odds-feed -am test-compile` passes
- [ ] 3.2 Add `adapters.outbound.KafkaEventPublisher` (key = `matchId`, failure logged with `matchId` and type), `NewTopic` beans (3 partitions), `Clock`/`RandomGenerator` beans and `adapters.inbound.SimulationScheduler`; verify `./mvnw -pl odds-feed test` passes (unit tests and `ArchitectureTest`)
- [ ] 3.3 Replace `ApplicationContextTest` with `OddsFeedKafkaIT` (Kafka `apache/kafka:4.4.0` with auto-create disabled, fast timings): topics exist with 3 partitions, every message key equals its payload `matchId`, and per match `CREATED` comes first, versions increase and `FINISHED` comes last; verify `./mvnw -pl odds-feed -am verify` passes (first Testcontainers run on this machine; fix Docker/WSL settings if needed and document them)
- [ ] 3.4 Run odds-feed against the Compose stack: verify in Kafka UI that both topics exist with 3 partitions and receive events, `/actuator/health` is `UP`, and after `docker compose stop kafka` for about 20 seconds and `docker compose start kafka` publishing resumes without restarting odds-feed (failures logged meanwhile)

## 4. bet-service: domain and application

- [ ] 4.1 Add `domain.MatchStatus` and `domain.Match` with forward-only `apply(...)` (design D4); verify `MatchTest` covers new match, finish with result, first event not `CREATED`, duplicate and stale events leaving state unchanged, and result never changing
- [ ] 4.2 Add `domain.Odds` with `supersedes(Long cachedVersion)`; verify `OddsTest` covers older, equal, newer and no cached version
- [ ] 4.3 Add application ports (`RecordMatchEvent`, `UpdateOdds`, `ListMatches`, `GetOdds`; out: `MatchRepository`, `OddsCache`) and the four services; verify service tests with in-memory fakes pass, and `GetOddsService` depends only on `OddsCache`

## 5. bet-service: PostgreSQL persistence

- [ ] 5.1 Add `spring-boot-starter-data-jpa`, `postgresql`, `flyway-core`, `flyway-database-postgresql` (and test deps `spring-boot-testcontainers`, `testcontainers` `postgresql`/`junit-jupiter`, `awaitility`), `db/migration/V1__create_matches.sql` (design D5) and datasource/JPA settings in `application.yml` (`bet_db`, `bet`/`bet`, `ddl-auto=validate`, `open-in-view=false`); verify `./mvnw -pl bet-service -am test-compile` passes
- [ ] 5.2 Add `MatchEntity`, `SpringDataMatchRepository`, `JpaMatchRepository` (implements `MatchRepository`), and a shared `TestcontainersConfiguration` (PostgreSQL `postgres:17.12-alpine`, `bet_db`/`bet`); verify `MatchPersistenceIT` shows Flyway created `matches`, save/find round trip, ordering by kickoff then id, and the `result_only_when_finished` CHECK rejecting an invalid row

## 6. bet-service: Redis odds cache

- [ ] 6.1 Add `spring-boot-starter-data-redis`, `odds-cas.lua` and `RedisOddsCache` (implements `OddsCache`, design D6), and add Redis `redis:7.4.12-alpine` to `TestcontainersConfiguration`; verify `RedisOddsCacheIT` covers first write, older/equal ignored, newer applied, `find` on a missing key, and 50 concurrent writers in random order ending at version 50 with exactly its prices

## 7. bet-service: Kafka consumers

- [ ] 7.1 Add `spring-kafka` and Kafka to `TestcontainersConfiguration`; configure the consumer (group `bet-service`, `earliest`, String deserializers, concurrency 3) and `DefaultErrorHandler` (`FixedBackOff(1s, 2)`, `EventSerializationException`/validation not retryable, skipped records logged with topic/partition/offset); add `MatchEventsListener` and `OddsUpdatedListener`; verify listener unit tests (JSON → use-case call, malformed payload throws `EventSerializationException`) pass

## 8. bet-service: REST API and end-to-end

- [ ] 8.1 Add `springdoc-openapi-starter-webmvc-ui` 2.8.17, `MatchController` (`GET /matches`, `GET /matches/{id}/odds`, OpenAPI annotations incl. 404), DTOs, `ApiExceptionHandler` and `spring.mvc.problemdetails.enabled=true`; verify `@WebMvcTest` tests cover the list with order and `[]`, odds 200, 404 and 400 as `application/problem+json`, and odds served while a `MatchRepository` mock fails on any call
- [ ] 8.2 Extend `ArchitectureTest` (application must not depend on adapters; odds application classes must not depend on `MatchRepository` or persistence types); verify it passes and fails when a temporary forbidden dependency is added (then removed)
- [ ] 8.3 Replace `ApplicationContextTest` with `ApplicationContextIT` (Kafka + PostgreSQL + Redis containers; health `UP`; `/v3/api-docs` lists both endpoints with the 404) and add `OddsFlowIT`: odds v3 then v2 → `GET /matches/{id}/odds` returns v3 within 10 s and still v3 afterwards; `CREATED`/`FINISHED` events → `GET /matches`; a malformed message followed by a valid one → valid one applied; verify `./mvnw -pl bet-service -am verify` passes

## 9. Full-system check and documentation

- [ ] 9.1 Run odds-feed and bet-service together against the Compose stack; verify `GET /matches` fills up and shows status changes, `GET /matches/{id}/odds` returns increasing versions over time, `redis-cli HGETALL odds:<id>` matches the API, Swagger UI at `http://localhost:8082/swagger-ui.html` lists and calls both endpoints, both health endpoints are `UP`, and `./scripts/smoke-infra.sh` still passes 13/13
- [ ] 9.2 Update `README.md`: running odds-feed and bet-service against the stack, simulator settings, the API and Swagger UI, inspecting `odds:{matchId}` in Redis, topics and their creator, and that `./scripts/verify.sh` now needs Docker for integration tests; verify every new command runs as written
- [ ] 9.3 Verify the whole build: `./scripts/verify.sh` exits 0 with unit and integration tests of all modules passing

## Workflow follow-up

- Push to `master` and confirm the CI run is green, with Testcontainers integration tests passing on the GitHub runner and the test-report artifact attached.
- Archive the change after review.
