# Tasks

## 1. Event contract in `common-events` (contract first)

- [x] 1.1 Add `BetPlacedEvent` (record; non-null fields named in messages; selection ∈ `Selections.ALL`; stake > 0 with ≤ 2 decimals; odds ≥ 1.01; stake/odds normalised to scale 2) and `Topics.BET_PLACED = "bet.placed"` with per-constant key Javadoc (design D1); verify `BetPlacedEventTest` covers the event-contracts "Bet placed event" scenarios and `./mvnw -pl common-events verify` passes
- [x] 1.2 Extend `EventJsonTest` with `BetPlacedEvent` round trip, the documented JSON sample parsing and being written byte-identical, and `occurredAt` as an ISO string; verify `./mvnw -pl common-events verify` passes, including `FrameworkFreeClasspathTest`

## 2. bet-service: domain

- [x] 2.1 Add `Odds.price(MatchResult)` and extend `OddsTest`; verify the test returns each of the three prices
- [x] 2.2 Add `BetStatus` (`PENDING`), `Bet` with `Bet.place(...)` and `restore(...)`, and `MatchClosedException`, `OddsChangedException`, `MatchNotFoundException`, `BetNotFoundException` (design D2); verify `BetTest` covers finished match, `CREATED`/`STARTED` accepted, odds mismatch with current odds, no odds, `2.1` vs `2.10` accepted, bet takes the cached price, stake ≤ 0 and 3-decimal stake rejected; `ArchitectureTest` still passes

## 3. bet-service: application

- [ ] 3.1 Add ports in `PlaceBet` (command + `PlacementResult`), `GetBet`, `ListUserBets`, and ports out `RateLimiter`, `IdempotencyStore` (`claim` → `Claimed`/`Completed`/`InProgress`/`Mismatch`, `complete`, `release`), `PlacedBets` (`add`, `findById`, `findByUser`; `BetAlreadyExistsException`), plus in-memory fakes in tests; verify `./mvnw -pl bet-service test-compile` passes
- [ ] 3.2 Add `PlaceBetService` (flow of design D3, SHA-256 fingerprint, deterministic `betId`, release on any failure after claim, duplicate-id backstop of D4) and `RateLimitedException`, `RequestInProgressException`, `IdempotencyKeyReusedException`, `ServiceUnavailableException`; verify `PlaceBetServiceTest` covers every application row of design D10
- [ ] 3.3 Add `GetBetService` and `ListUserBetsService`; verify unit tests cover found, not found (`BetNotFoundException`) and newest-first ordering from the port

## 4. bet-service: persistence (bets + outbox)

- [ ] 4.1 Add `db/migration/V2__create_bets_and_outbox.sql` exactly as design D6; verify `BetPersistenceIT` shows Flyway V2 applied, and CHECKs reject stake 0, odds 1.00, selection `3`, status `ACCEPTED`, and a `SENT` row without `sent_at`
- [ ] 4.2 Add `BetEntity` (`@Version`), `OutboxEntity`, Spring Data repositories, `BetPlacedEventMapper` and `JpaPlacedBets` (one `@Transactional` `add` using `EntityManager.persist` for bet + outbox, reads by id and by user newest first); verify `BetPersistenceIT` covers add → one bet + one `PENDING` outbox row whose key/payload `betId` match, a duplicate id → `BetAlreadyExistsException` with no extra rows, and user ordering

## 5. bet-service: Redis rate limit and idempotency

- [ ] 5.1 Add `BetsProperties` (`betstream.bets.*`, design D11), `rate-limit.lua` and `RedisRateLimiter` (wraps Redis `DataAccessException` in `ServiceUnavailableException`); verify `RedisRateLimiterIT` covers N allowed and N+1 refused, independence per user, the next window allowed again, and a unit test with a failing template shows the wrapping
- [ ] 5.2 Add `RedisIdempotencyStore` (`SET NX EX` claim, `SET XX EX` complete, `idem-release.lua` compare-and-delete; design D4); verify `RedisIdempotencyStoreIT` covers claim/complete/replay, mismatch, in-progress, release deleting only its own claim, TTLs set, and 20 concurrent claims yielding exactly one `Claimed`

## 6. bet-service: REST API

- [ ] 6.1 Add `spring-boot-starter-validation` to `bet-service/pom.xml`; verify `./mvnw -pl bet-service -am test-compile` passes and `dependency:tree` shows Hibernate Validator
- [ ] 6.2 Wire the new services in `ApplicationConfig` (plus a `Clock` bean); add `BetController` `POST /bets` (headers, `PlaceBetRequest` validation, 202 + `Location`) and the `ApiExceptionHandler` mappings of design D8, with OpenAPI annotations; verify `@WebMvcTest` `BetControllerTest` covers 202, each 400 case of bet-placement "Request validation" and "User identification" (field named in `errors`), 404, both 409 reasons with `currentOdds`/`version`, 409 in progress, 422, 429 with `Retry-After`, 503
- [ ] 6.3 Add `GET /bets/{id}` and `UserBetsController` `GET /users/{id}/bets` with `BetResponse` and OpenAPI annotations; verify `@WebMvcTest` tests cover 200 with scale-2 amounts, 404 and 400 as `application/problem+json`, newest-first list and `[]`

## 7. bet-service: outbox relay

- [ ] 7.1 Add `KafkaProducerConfig` (String serializers, `acks=all`, idempotence, timeouts of design D7), `KafkaTopicsConfig` (`bet.placed`, 3 partitions), `@EnableScheduling` and `betstream.outbox.*` properties; verify `./mvnw -pl bet-service test` passes and `ApplicationContextIT` asserts `bet.placed` exists with 3 partitions
- [ ] 7.2 Add `OutboxRelay` (`TransactionTemplate`, `FOR UPDATE SKIP LOCKED` batch, ordered synchronous sends with timeout, mark `SENT` + `sent_at`, stop on first failure, switchable by `betstream.outbox.enabled`); verify `OutboxRelayTest` (mocked `KafkaTemplate`) covers ordered send with key/payload and marking, failure on the 2nd of 3 rows leaving rows 2–3 pending, and recovery on the next run; and `BetPersistenceIT` shows a second transaction gets none of the rows locked by the first

## 8. bet-service: end-to-end and architecture

- [ ] 8.1 Extend `ArchitectureTest` (domain and application must not depend on `pl.betstream.events`); verify it passes and fails when a temporary forbidden import is added (then removed)
- [ ] 8.2 Add `BetPlacementIT` (all containers; matches and odds fed through Kafka): same `Idempotency-Key` twice → one bet, one outbox row, same `betId`; 10 concurrent same-key requests → one bet; `@MockitoSpyBean` outbox repository failing → 5xx and no bet row; finished match and changed odds → 409; N+1 requests → 429; `GET /bets/{id}` and `GET /users/{id}/bets`; verify it passes
- [ ] 8.3 Add relay delivery to `BetPlacementIT` (test consumer on `bet.placed`): within 10 s a message whose key is the `betId` and whose payload parses as the matching `BetPlacedEvent`, and the outbox row is `SENT` with `sent_at`; extend `ApplicationContextIT` so `/v3/api-docs` lists `POST /bets` (with both headers and 202/409/429), `GET /bets/{id}` (with 404) and `GET /users/{id}/bets`; verify `./mvnw -pl bet-service -am verify` passes

## 9. Full-system check and documentation

- [ ] 9.1 Update `README.md`: placing a bet with `curl` (headers, body, 202/409/429 examples), reading bets, inspecting `bets`/`outbox` in Postgres, `bet.placed` in Kafka UI and `idem:*`/`rl:*` in Redis, the `betstream.bets.*`/`betstream.outbox.*` settings, and a "Design decisions" entry for "Redis unavailable → reject bets (503)", outbox and deterministic `betId`; verify every new command runs as written
- [ ] 9.2 Run odds-feed and bet-service against the Compose stack: place a bet with odds from `GET /matches/{id}/odds` → 202; repeat with the same key → same `betId`; stale `expectedOdds` → 409 with current odds; 6 quick bets → one 429; the message appears on `bet.placed` in Kafka UI with key `betId` and the outbox row is `SENT`; with `docker compose stop kafka` a new bet stays `PENDING` in `outbox` and is sent after `docker compose start kafka` without restarting bet-service
- [ ] 9.3 Verify the whole build: `./scripts/verify.sh` exits 0 with unit and integration tests of all modules passing

## Workflow follow-up

- Push to `master` and confirm the CI run is green.
- Archive the change after review (syncs `bet-placement`, `outbox-relay`, `bet-history` and the `event-contracts` delta into main specs).
