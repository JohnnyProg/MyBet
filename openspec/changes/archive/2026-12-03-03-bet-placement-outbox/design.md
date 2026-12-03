# Design

## Context

Motivation and scope: see proposal.md. Requirements: `specs/bet-placement`, `specs/outbox-relay`, `specs/bet-history`, and the `event-contracts` delta.

Current state, from Stage 2:
- `common-events` has `MatchEvent`, `OddsUpdatedEvent`, `Topics`, `Selections`, `Markets` and `EventJson` (Jackson; ISO timestamps; `BigDecimal` for floats; tolerant reader; validation in compact constructors). It is framework-free (`FrameworkFreeClasspathTest`).
- bet-service is hexagonal: `domain` (`Match`, `MatchStatus`, `MatchResult`, `Odds`), `application` (plain-Java use cases wired in `config.ApplicationConfig`, ports `MatchRepository`, `OddsCache`), `adapters.inbound` (Kafka listeners, `MatchController`, `ApiExceptionHandler` with problem details), `adapters.outbound` (JPA `matches`, Redis `odds:{matchId}` hash + Lua CAS). ArchUnit enforces layering and the "odds read path never touches the DB" rule.
- `bet_db` has `V1__create_matches.sql`; JPA runs with `ddl-auto=validate`. bet-service is only a Kafka consumer so far; no producer, no scheduling.
- ITs share `TestcontainersConfiguration` (Kafka `apache/kafka:4.4.0` with auto-create off, `postgres:17.12-alpine`, `redis:7.4.12-alpine`).

Constraints: CLAUDE.md invariants 1 (framework-free domain), 2 (only bet-service touches `bet_db`), 3 (contract first), 4 (outbox for business writes emitting events; `@Version` on mutable aggregates).

## Goals / Non-Goals

**Goals:**
- No lost `bet.placed` and no duplicate bet, under double clicks, client retries, a crashed instance, and Kafka being down.
- Placement rules (open match, current odds) testable without Spring, Redis or a database.
- Everything a reviewer needs to see the outbox working: rows in `outbox`, messages in Kafka UI, keys `idem:*` and `rl:*` in Redis.

**Non-Goals:**
- Outbox cleanup / retention of `SENT` rows; pagination of `GET /users/{id}/bets`; authorization (any caller can read any user's bets).
- Debezium/CDC-based outbox; Kafka transactions.
- Closing the millisecond window in which a match finishes between the check and the commit (see Risks).

## Decisions

### D1. Contract first: `BetPlacedEvent` in `common-events`

| Type | Fields | Topic | Key |
|---|---|---|---|
| `BetPlacedEvent` (record) | `UUID eventId`, `UUID betId`, `UUID userId`, `UUID matchId`, `String selection`, `BigDecimal stake`, `BigDecimal odds`, `Instant occurredAt` | `bet.placed` | `betId` |
| `Topics.BET_PLACED` | `"bet.placed"` | – | – |

- Compact-constructor validation, like the existing events: all fields non-null (message starts with the field name); `selection` ∈ `Selections.ALL`; `stake > 0` with at most 2 decimals (rejecting `1.005` rather than rounding — money is never rounded silently); `odds ≥ OddsUpdatedEvent.MIN_PRICE`. Stake and odds are normalised with `setScale(2)` so `50` and `50.00` make equal events and the wire shows `50.00`.
- No changes to `EventJson`: the record needs no annotations and its existing mapper settings (BigDecimal, ISO time, no type info) already give the documented JSON.
- `Topics` Javadoc changes from "every topic is keyed by matchId" to a per-constant note on the key.
- Tests: `BetPlacedEventTest` (validation, normalisation) and `EventJsonTest` extended (round trip, documented JSON parses and is written byte-identical).
- *Alternative:* `selection` as an enum — rejected for the same reason as in Stage 2 (Jackson annotations in the contract module, and consumers would need the enum class).

### D2. bet-service structure

```
domain             Bet            id, userId, matchId, selection(MatchResult), stake, odds, status, createdAt
                                  static place(id, userId, Match, selection, stake, expectedOdds,
                                               Optional<Odds> currentOdds, Instant now) -> Bet
                   BetStatus      PENDING   (Stage 4 adds ACCEPTED / REJECTED)
                   Odds           + price(MatchResult selection)
                   MatchClosedException, OddsChangedException(Optional<Odds> current),
                   MatchNotFoundException, BetNotFoundException
application        PlaceBetService     (port in PlaceBet)       rate limit -> idempotency -> rules -> store
                   GetBetService       (port in GetBet)
                   ListUserBetsService (port in ListUserBets)
                   ports out: RateLimiter, IdempotencyStore, PlacedBets, MatchRepository, OddsCache
adapters.inbound   web: BetController (POST /bets, GET /bets/{id}), UserBetsController (GET /users/{id}/bets),
                        request/response DTOs, ApiExceptionHandler (+ new mappings)
adapters.outbound  persistence: BetEntity, OutboxEntity, Spring Data repos, JpaPlacedBets (PlacedBets adapter)
                   redis: RedisRateLimiter (+ rate-limit.lua), RedisIdempotencyStore (+ idem-release.lua)
                   outbox: OutboxRelay (@Scheduled), BetPlacedEventMapper
config             ApplicationConfig (+ new services), KafkaProducerConfig, KafkaTopicsConfig (bet.placed),
                   BetsProperties (@ConfigurationProperties "betstream.bets"), Clock bean, @EnableScheduling
```
- **Selection = `MatchResult`.** A selection is a predicted result with the same codes `1`/`X`/`2`; reusing the enum makes settlement (Stage 5) a plain `bet.selection() == match.result()`.
- **Placement rules live in `Bet.place`**: `match.status() == FINISHED` → `MatchClosedException`; no odds, or `odds.price(selection).compareTo(expectedOdds) != 0` → `OddsChangedException` carrying the current odds (if any). The bet takes the *cached* price (equal to the expected one numerically, scale 2). Stake rules (> 0, ≤ 2 decimals) are re-checked in the domain even though the web layer validates first.
- **Application stays free of Spring and of `common-events`** (as in Stage 2). The `bet.placed` payload is built in the outbound adapter (`BetPlacedEventMapper`), so the contract type enters bet-service only at its edges.

### D3. Request flow of `POST /bets`

```
BetController  -- header/body validation (400) -->  PlaceBetService.place(cmd)
  1. rateLimiter.tryAcquire(userId)                   false -> RateLimitedException        -> 429 + Retry-After: 1
  2. idempotency.claim(key, fingerprint)
       Claimed            -> continue
       Completed(result)  -> return result (replay)                                        -> 202 (original body)
       InProgress         -> RequestInProgressException                                     -> 409
       Mismatch           -> IdempotencyKeyReusedException                                  -> 422
  3. matches.findById(matchId)  empty -> MatchNotFoundException                             -> 404
  4. oddsCache.find(matchId); Bet.place(...)   MatchClosed / OddsChanged                    -> 409
  5. placedBets.add(bet)   (one DB transaction: bets + outbox)
  6. idempotency.complete(key, fingerprint, result)                                         -> 202 + Location
  on any exception after 2: idempotency.release(key, fingerprint); rethrow
```
- Order follows `docs/ARCHITECTURE.md` 4B: rate limit before idempotency, so replays also count against the limit (they are cheap but still requests).
- Match status is read from `bet_db` (catalog), odds from Redis. Both reads are outside the write transaction; the transaction contains only the two inserts.
- **Fingerprint** = SHA-256 (hex) of `userId|matchId|selection|stake(scale 2)|expectedOdds(scale 2)`, computed in the application with `java.security.MessageDigest`, so `2.1` and `2.10` are the same request.

### D4. HTTP idempotency in Redis

- Key `idem:{Idempotency-Key}` → JSON string `{"state":"IN_PROGRESS"|"DONE","fingerprint":"…","betId":"…","status":"PENDING"}`.
- `claim`: `SET idem:{k} {IN_PROGRESS,fp} NX EX 30` (in-progress TTL, configurable). On failure `GET` and classify: `DONE` + same fp → `Completed`; same fp but `IN_PROGRESS` → `InProgress`; other fp → `Mismatch`. If the key vanished between `SET NX` and `GET` (TTL expiry), retry the claim once.
- `complete`: `SET idem:{k} {DONE,fp,betId,status} XX EX 86400` (24 h, configurable).
- `release`: Lua compare-and-delete — delete only if the stored value is still our `IN_PROGRESS` with our fingerprint, so a slow request never deletes another request's claim.
- Only the outcome of a 202 is stored; every refusal releases the key (bet-placement "Refused requests can be retried with the same key"). The replayed response is rebuilt from `betId` + `status`, which is exactly the original 202 body.
- **Backstop for lost keys: deterministic `betId`.** `betId = UUID.nameUUIDFromBytes("bet:" + idempotencyKey)` (v3). If the instance dies after the DB commit but before `complete`, the claim expires after 30 s and a retry passes the claim; its insert then hits the `bets` primary key. `PlacedBets.add` reports `BetAlreadyExists`, and the service loads the stored bet: same user/match/selection/stake → replay 202 with it and `complete` the key; otherwise → 422. The same backstop covers a Redis restart without persistence. Inserts use `EntityManager.persist` (not Spring Data `save`, which would `merge` an entity with an assigned id) so a duplicate id is a constraint violation, never an update.
- *Alternatives:* `idem:{userId}:{key}` — rejected to keep the documented `idem:{key}` and because the fingerprint already binds the key to the user (422 on reuse by another user). Storing idempotency keys in a Postgres table — stronger, but the architecture assigns this to Redis and the deterministic id gives the DB-level guarantee anyway. Random `betId` — leaves a duplicate-bet window after a crash.

### D5. Rate limit in Redis

- Fixed one-second window: Lua `rate-limit.lua` does `INCR rl:bets:{userId}:{epochSecond}`; on the first increment `EXPIRE 2`; returns the count. Allowed if `count ≤ N` (`betstream.bets.rate-limit.per-second`, default 5). Atomic, one round trip, shared by all instances.
- 429 carries `Retry-After: 1` and a problem-details body.
- *Alternatives:* sliding window (sorted set) or token bucket — smoother but more code; a fixed window is what "N per second" literally says and is easy to verify in a test. Bucket4j — an extra dependency for one counter.

### D6. Persistence: `V2__create_bets_and_outbox.sql`

```sql
CREATE TABLE bets (
    id          uuid          PRIMARY KEY,
    user_id     uuid          NOT NULL,
    match_id    uuid          NOT NULL,
    selection   varchar(1)    NOT NULL CHECK (selection IN ('1','X','2')),
    stake       numeric(12,2) NOT NULL CHECK (stake > 0),
    odds        numeric(8,2)  NOT NULL CHECK (odds >= 1.01),
    status      varchar(16)   NOT NULL CONSTRAINT bets_status_check CHECK (status IN ('PENDING')),
    created_at  timestamptz   NOT NULL,
    version     bigint        NOT NULL DEFAULT 0
);
CREATE INDEX bets_user_created_idx ON bets (user_id, created_at DESC, id DESC);

CREATE TABLE outbox (
    id            uuid         PRIMARY KEY,           -- = the event's eventId
    aggregate_id  uuid         NOT NULL,              -- betId
    topic         varchar(100) NOT NULL,
    message_key   varchar(100) NOT NULL,
    payload       text         NOT NULL,              -- JSON exactly as published
    status        varchar(16)  NOT NULL CHECK (status IN ('PENDING','SENT')),
    created_at    timestamptz  NOT NULL,
    sent_at       timestamptz,
    CONSTRAINT sent_at_when_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);
CREATE INDEX outbox_pending_idx ON outbox (created_at, id) WHERE status = 'PENDING';
```
- No foreign key from `bets.match_id` to `matches`: the catalog is a projection of another service's events and may lag; the existence check is done in the application.
- `bets_status_check` is named so Stage 4 can replace it when `ACCEPTED`/`REJECTED` arrive. `version` (`@Version` on `BetEntity`) is unused by this stage's inserts but required by invariant 4 for Stage 4's status updates.
- `payload` is `text`, not `jsonb`: `jsonb` reorders keys and normalises whitespace, and the relay should publish byte-for-byte what was written.
- `JpaPlacedBets.add(Bet)` is the single `@Transactional` method: `persist(BetEntity)`, build `BetPlacedEvent` (random `eventId`, `occurredAt = bet.createdAt`) via `BetPlacedEventMapper`, `EventJson.write`, `persist(OutboxEntity PENDING)`. Read side: `findById`, `findByUserIdOrderByCreatedAtDescIdDesc`.
- *Why the transaction sits in the adapter, not the application:* the application is plain Java without Spring (`@Transactional` would need Spring there, or a "transaction runner" port). One adapter method that writes both rows is the simplest way to make the atomicity structural. *Alternative:* separate `BetRepository` and `Outbox` ports joined by a transaction in the application — more flexible for future use cases, but needs that extra port; revisit when a second outbox event (Stage 4's `bet.accepted`) appears.

### D7. Outbox relay

- `adapters.outbound.outbox.OutboxRelay`, `@Scheduled(fixedDelayString = "${betstream.outbox.poll-interval:500ms}")`, enabled by `@EnableScheduling` (property `betstream.outbox.enabled`, default `true`, lets tests switch it off).
- Each run in one `TransactionTemplate` transaction:
  1. `SELECT … FROM outbox WHERE status='PENDING' ORDER BY created_at, id LIMIT :batch FOR UPDATE SKIP LOCKED` (batch default 100) — a second instance skips rows the first holds (outbox-relay "Single publisher per record").
  2. For each row in order: `kafkaTemplate.send(topic, key, payload).get(sendTimeout)` (default 5 s); on success set `SENT`, `sent_at = now`.
  3. On the first failure: log (outbox id, topic, key, cause) and stop the run; successful rows of this run still commit; the failed and later rows stay `PENDING` (outbox-relay "Order per key").
- Producer (`KafkaProducerConfig`, String serializers): `acks=all`, `enable.idempotence=true`, `max.block.ms=2000`, `request.timeout.ms=3000`, `delivery.timeout.ms=5000` — a missing broker fails a send within the 5 s bound instead of blocking the scheduler thread for a minute.
- At-least-once: a crash after the broker ack but before commit re-publishes the row; the copy has the same `eventId` (it is the outbox `id`, stored in the payload). Consumers dedupe with `processed_events` in Stage 4/6.
- Topic: `KafkaTopicsConfig` in bet-service declares `NewTopic bet.placed` (3 partitions, RF 1) — the producer owns its topic, as odds-feed does for its own.
- *Why the relay is an outbound adapter, not an application use case:* it contains no business rule; it moves rows between two pieces of infrastructure under one DB transaction. *Alternatives:* Debezium / CDC — new infrastructure; Kafka transactions — do not span the Postgres write; publishing directly after commit with the outbox only as fallback — two code paths for the same event.

### D8. Web layer and error mapping

- Headers: `@RequestHeader("X-User-Id") UUID`, `@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String`. Body `PlaceBetRequest(UUID matchId, @Pattern("1|X|2") String selection, @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal stake, @NotNull @DecimalMin("1.01") BigDecimal expectedOdds)` with `@Valid`. Requires `spring-boot-starter-validation`.
- `ApiExceptionHandler` additions (all `ProblemDetail`, `application/problem+json`):

| Exception | Status | Extra properties |
|---|---|---|
| `MethodArgumentNotValidException`, `HandlerMethodValidationException`, `MissingRequestHeaderException`, type mismatch on headers | 400 | `errors: [{field, message}]` |
| `MatchNotFoundException`, `BetNotFoundException` | 404 | `matchId` / `betId` |
| `MatchClosedException` | 409 | `matchId`, `reason: MATCH_FINISHED` |
| `OddsChangedException` | 409 | `reason: ODDS_CHANGED`, `currentOdds {1,X,2}`, `version` (absent when no odds) |
| `RequestInProgressException` | 409 | `reason: REQUEST_IN_PROGRESS` |
| `IdempotencyKeyReusedException` | 422 | – |
| `RateLimitedException` | 429 | header `Retry-After: 1` |
| `ServiceUnavailableException` (Redis adapters wrap `DataAccessException` from Redis) | 503 | – |

- 202 body `{"betId": "...", "status": "PENDING"}` with `Location: /bets/{betId}`; a replay returns the identical response.
- `BetResponse(id, userId, matchId, selection, stake, odds, status, createdAt)` for both read endpoints; amounts as JSON numbers with scale 2.
- OpenAPI: `@Operation`/`@ApiResponse`/`@Parameter(in = HEADER)` on the controllers, like `MatchController`.

### D9. Redis unavailable → reject

- Placement needs Redis three times (limit, idempotency, odds). Without it we could not guarantee "no duplicate bet" or "current odds", so `POST /bets` answers 503 (bet-placement "Redis unavailable"). The README "Design decisions" section records this choice, as `docs/ARCHITECTURE.md` section 5 asks. Falling back to Postgres odds is not possible: odds are not stored there.

### D10. Tests

| Level | Tests |
|---|---|
| common-events | `BetPlacedEventTest`; `EventJsonTest` + round trip and documented JSON for `BetPlacedEvent` |
| domain (unit) | `BetTest`: finished match → `MatchClosedException`; `CREATED`/`STARTED` accepted; odds mismatch → `OddsChangedException` with current odds; no odds → `OddsChangedException` without odds; `2.1` vs `2.10` accepted; stake ≤ 0 / 3 decimals rejected; `OddsTest` + `price(selection)` |
| application (unit, fakes) | `PlaceBetServiceTest`: happy path stores one bet; rate limited → nothing stored; replay returns original; in progress → 409; mismatch → 422; refusal and store failure release the key; duplicate `betId` backstop → replay / 422; fingerprint ignores scale |
| web (`@WebMvcTest`) | every row of the D8 table, 202 + `Location`, GET endpoints 200/404/400, ordering of user bets |
| Redis (IT) | `RedisRateLimiterIT` (N allowed, N+1 refused, per-user, next window); `RedisIdempotencyStoreIT` (claim/complete/replay/mismatch/release-only-own, 20 concurrent claims → one `Claimed`) |
| persistence (IT) | `BetPersistenceIT`: Flyway V2 applied; CHECK constraints; duplicate id → `BetAlreadyExists`; `SKIP LOCKED` — a second transaction sees none of the rows locked by the first |
| relay (unit) | `OutboxRelayTest` with mocked `KafkaTemplate`: sends in order with key/payload, marks sent; failure on row 2 → row 1 sent, rows 2–3 pending; next run after recovery sends them |
| end-to-end (IT) | `BetPlacementIT`: same key twice → one bet, one outbox row, same `betId`; 10 concurrent same-key requests → one bet; atomicity — `@MockitoSpyBean` on the outbox Spring Data repository throws → 5xx, `bets` count unchanged; relay — a test consumer reads `bet.placed` within 10 s, key = `betId`, payload parses as `BetPlacedEvent`, outbox row `SENT`; 409 on finished match and changed odds via real Kafka-fed catalog/odds; 429 after N requests; GET endpoints |

- `ApplicationContextIT` extended: `/v3/api-docs` contains the three new endpoints; `bet.placed` exists with 3 partitions.
- `ArchitectureTest` extended: `domain` and `application` must not depend on `pl.betstream.events` (contract types only in adapters).

### D11. Configuration (`betstream.*`)

| Property | Default |
|---|---|
| `betstream.bets.rate-limit.per-second` | 5 |
| `betstream.bets.idempotency.ttl` | 24h |
| `betstream.bets.idempotency.in-progress-ttl` | 30s |
| `betstream.outbox.enabled` | true |
| `betstream.outbox.poll-interval` | 500ms |
| `betstream.outbox.batch-size` | 100 |
| `betstream.outbox.send-timeout` | 5s |

## Risks / Trade-offs

- [A match finishes between the status check and the commit, so a bet lands on a finished match] → the window is milliseconds and odds-feed stops sending odds once finished; accepted for Stage 3. Stage 5 settlement can reject bets whose `created_at` is after the finish time.
- [Odds change between the check and the commit] → the bet is placed at the price the user saw, which was current at check time — the usual bookmaker semantics.
- [The relay holds a DB transaction while waiting for Kafka] → bounded by `send-timeout` 5 s per row and stop-on-first-failure; batches are small. Revisit if throughput tests (Stage 8, k6) show contention.
- [`outbox` grows forever (`SENT` rows kept)] → useful for the demo; a cleanup job is a later concern (non-goal). The partial index keeps polling fast.
- [Replays count against the rate limit] → follows the documented order; a client retrying more than N times per second gets 429 and retries later with the same key, still safely.
- [Global `idem:{key}` namespace: two users choosing the same key collide (422)] → clients use UUIDs; documented in OpenAPI.
- [Deterministic `betId` from the idempotency key is predictable] → no authorization in this project anyway; ids are not secrets.
- [In-progress TTL (30 s) shorter than a very slow request] → then a concurrent retry could proceed; the `betId` primary key still prevents a second bet.
- [No consumer of `bet.placed` yet, so at-least-once duplicates are unobservable] → Stage 4 adds `processed_events` in wallet-service; invariant 4's consumer rule does not apply here because this change adds no consumer.

## Migration Plan

- Flyway applies `V2` on bet-service's next start against the existing `bet_db`; `matches` is untouched.
- bet-service creates `bet.placed` on start; no Compose changes.
- Rollback: revert the commit and `docker compose down -v` (or drop `bets`, `outbox` and the `flyway_schema_history` row for V2).
