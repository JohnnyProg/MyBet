# Design

## Context

Motivation and scope: see proposal.md. Requirements: `specs/wallet`, `specs/funds-reservation`, `specs/bet-acceptance`, `specs/bet-status-stream`, and the deltas to `event-contracts`, `outbox-relay` and `bet-history`.

Current state, after Stage 3:
- `common-events` has `MatchEvent`, `OddsUpdatedEvent`, `BetPlacedEvent`, `Topics`, `Selections`, `Markets` and `EventJson` (Jackson, ISO timestamps, `BigDecimal`, tolerant reader, validation in compact constructors). It is framework-free (`FrameworkFreeClasspathTest`).
- bet-service is hexagonal with plain-Java use cases wired in `config.ApplicationConfig`. `PlacedBets.add` (adapter `JpaPlacedBets`) writes bet + `bet.placed` outbox row in one `@Transactional` method; Stage 3 design D6 said to revisit this when a second outbox event (`bet.accepted`) appears. `OutboxRelay` polls with `FOR UPDATE SKIP LOCKED`. `bets.status` has a named check `bets_status_check` (`PENDING` only) and a `version` column (`@Version` on `BetEntity`). `KafkaConsumerConfig` retries a failing record twice, 1 s apart, then logs and skips; unreadable payloads are skipped at once. ArchUnit forbids `pl.betstream.events` in domain/application.
- wallet-service is an empty skeleton: web + actuator only, `domain`/`application`/`adapters` packages with `package-info`, an `ApplicationContextTest` that starts without infrastructure, and an `ArchitectureTest` with domain rules. `wallet_db` and role `wallet` already exist (Compose init script); port 8083.

Constraints: `openspec/CLAUDE.md` invariants 1 (framework-free domain), 2 (only wallet-service touches `wallet_db`), 3 (contract first), 4 (outbox; `@Version` + `CHECK (available >= 0)` for wallets). Invariant 4's `processed_events` rule is deferred to Stage 6 by the user's scope (see proposal and Risks).

## Goals / Non-Goals

**Goals:**
- Money is never created, lost or reserved twice: every balance change has exactly one ledger row in the same transaction; the database enforces non-negative balances and one reservation per bet.
- Both services stay independent: they share only `common-events` types and Kafka topics.
- Balance rules testable without Spring, Kafka or a database.
- Each half of the saga proven against real Kafka/Postgres/Redis, using the shared contract types on both sides.

**Non-Goals:**
- Releasing or consuming reservations (Stage 5), `processed_events` and DLT (Stage 6), retry tuning for optimistic-lock conflicts.
- A shared Spring "outbox" library; cross-instance SSE fan-out; authentication on wallet endpoints.
- A single test running both services together (user decision: per-service ITs).

## Decisions

### D1. Contracts first: three events in `common-events`

| Type | Fields | Topic | Key |
|---|---|---|---|
| `WalletFundsReservedEvent` | `UUID eventId`, `UUID betId`, `UUID userId`, `BigDecimal amount`, `Instant occurredAt` | `wallet.funds-reserved` | `betId` |
| `WalletFundsRejectedEvent` | `UUID eventId`, `UUID betId`, `UUID userId`, `BigDecimal amount`, `String reason`, `Instant occurredAt` | `wallet.funds-rejected` | `betId` |
| `BetAcceptedEvent` | `UUID eventId`, `UUID betId`, `UUID userId`, `UUID matchId`, `String selection`, `BigDecimal stake`, `BigDecimal odds`, `Instant occurredAt` | `bet.accepted` | `matchId` |
| `Topics` | `WALLET_FUNDS_RESERVED`, `WALLET_FUNDS_REJECTED`, `BET_ACCEPTED` | – | Javadoc per constant |
| `RejectionReasons` | `INSUFFICIENT_FUNDS`, `WALLET_NOT_FOUND`, `ALL` | – | – |

- Same style as `BetPlacedEvent`: non-null checks whose message starts with the field name; amounts > 0 with ≤ 2 decimals, normalised with `setScale(2)`; `reason ∈ RejectionReasons.ALL`; `BetAcceptedEvent` repeats `BetPlacedEvent`'s selection/stake/odds rules.
- `reason` is a `String` + constants class, not an enum, for the reason `selection` is (Stage 2/3): no Jackson annotations in the contract, consumers need no shared enum. Unknown reasons are rejected so a typo cannot pass silently.
- `BetAcceptedEvent` duplicates the bet fields rather than referencing `bet.placed`: settlement-service (Stage 5) builds its projection from `bet.accepted` alone.
- The stake validation shared by `BetPlacedEvent` and `BetAcceptedEvent` moves to a package-private helper `Amounts` (`requireMoney(name, value)`); `BetPlacedEvent`'s behaviour and messages stay unchanged.
- Tests: `WalletFundsReservedEventTest`, `WalletFundsRejectedEventTest`, `BetAcceptedEventTest`; `EventJsonTest` gets round trips and the three documented JSON samples written byte-identical.
- *Alternative:* one `WalletFundsDecisionEvent` with an `outcome` field on one topic — rejected: the architecture lists two topics and two separate types make each consumer method trivial.

### D2. Transactions in the application: a `Transactions` port

Stage 3 put the transaction inside one adapter method. Stage 4's use cases are read-decide-write (load wallet, apply rule, save wallet + ledger + outbox), which does not fit one adapter call without moving rules into the adapter. Both services get an application port:

```java
public interface Transactions { <T> T inTransaction(Supplier<T> work); }
```
implemented in `adapters.outbound.persistence.SpringTransactions` with `TransactionTemplate`. The application stays Spring-free; in-memory fakes just call `work.get()`. Adapters inside the work join the transaction (Spring's propagation `REQUIRED` on `@Transactional` repositories). bet-service's existing `PlacedBets.add` stays as it is (no reason to churn Stage 3 code).
- *Alternative:* adapter methods taking a `UnaryOperator<Wallet>` — hides the flow and the outbox write behind a callback; harder to read and test.

### D3. wallet-service structure

```
domain             Wallet          userId, available, reserved, version
                                   static open(userId); deposit(amount) -> Wallet; reserve(amount) -> Wallet
                   LedgerEntry     id, userId, type, amount, Optional<betId>, createdAt
                                   static deposit(id, userId, amount, now); reservation(id, userId, betId, amount, now)
                   LedgerEntryType DEPOSIT, RESERVE
                   Money           validation helpers (> 0, ≤ 2 decimals, scale 2; deposit ≤ 1 000 000.00)
                   InsufficientFundsException, WalletNotFoundException
application        DepositService        (port in Deposit)       idempotency -> tx(open-if-missing, deposit, ledger)
                   GetWalletService      (port in GetWallet)
                   ReserveFundsService   (port in ReserveFunds)  tx(dedupe, load, reserve|reject, ledger, outcome)
                   ports out: Wallets, Ledger, FundsOutcomes, IdempotencyStore, Transactions
                   exceptions: ConcurrentWalletUpdateException, IdempotencyKeyReusedException,
                               RequestInProgressException, ServiceUnavailableException
adapters.inbound   web: WalletController (POST deposits, GET wallet), DTOs, ApiExceptionHandler
                   kafka: BetPlacedListener
adapters.outbound  persistence: WalletEntity(@Version), LedgerEntryEntity, OutboxEntity, Spring Data repos,
                                JpaWallets, JpaLedger, SpringTransactions
                   outbox: OutboxFundsOutcomes (FundsOutcomes -> outbox rows), FundsEventMapper, OutboxRelay
                   redis: RedisIdempotencyStore (+ idem-release.lua)
config             ApplicationConfig, KafkaConsumerConfig, KafkaProducerConfig, KafkaTopicsConfig,
                   WalletProperties, OutboxProperties, SchedulingConfig, Clock bean
```
- `Wallet` is immutable; operations return a new `Wallet` with the same `version` (the adapter's `@Version` increments it). `reserve` throws `InsufficientFundsException` when `available < amount`. Domain is the first line, the DB checks (D4) the last.
- Same layering and ArchUnit rules as bet-service, including "core does not depend on `pl.betstream.events`".

### D4. `wallet_db` schema: `V1__create_wallets_ledger_outbox.sql`

```sql
CREATE TABLE wallets (
    user_id    uuid          PRIMARY KEY,
    available  numeric(14,2) NOT NULL DEFAULT 0 CONSTRAINT wallets_available_non_negative CHECK (available >= 0),
    reserved   numeric(14,2) NOT NULL DEFAULT 0 CONSTRAINT wallets_reserved_non_negative  CHECK (reserved  >= 0),
    version    bigint        NOT NULL DEFAULT 0,
    created_at timestamptz   NOT NULL
);

CREATE TABLE transactions (                       -- the ledger
    id         uuid          PRIMARY KEY,
    wallet_id  uuid          NOT NULL REFERENCES wallets (user_id),
    type       varchar(16)   NOT NULL CONSTRAINT transactions_type_check CHECK (type IN ('DEPOSIT','RESERVE')),
    amount     numeric(14,2) NOT NULL CHECK (amount > 0),
    bet_id     uuid,
    created_at timestamptz   NOT NULL,
    CONSTRAINT bet_id_iff_bet_type CHECK ((type = 'DEPOSIT') = (bet_id IS NULL))
);
CREATE INDEX transactions_wallet_created_idx ON transactions (wallet_id, created_at);
CREATE UNIQUE INDEX transactions_one_reserve_per_bet ON transactions (bet_id) WHERE type = 'RESERVE';

CREATE FUNCTION transactions_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'transactions is append-only: % not allowed', TG_OP; END $$;
CREATE TRIGGER transactions_no_update_delete BEFORE UPDATE OR DELETE ON transactions
    FOR EACH ROW EXECUTE FUNCTION transactions_append_only();

CREATE TABLE outbox ( ... same columns, checks and partial index as bet_db's outbox ... );
```
- `numeric(14,2)`: up to 999 999 999 999.99, far above any reachable balance given the per-deposit cap.
- The partial unique index is the DB backstop of "stake reserved at most once per bet" — the closest thing to consumer idempotency without `processed_events`.
- `transactions_type_check` is named so Stage 5 can add `RELEASE`/`PAYOUT`; `TRUNCATE` is not blocked (test cleanup uses it).
- `wallets.version` + `WalletEntity @Version` satisfies invariant 4.
- *Alternative:* `REVOKE UPDATE, DELETE` instead of a trigger — does not apply to the table owner, which is the `wallet` role itself.

### D5. Deposits: flow and idempotency

```
WalletController -- validation (400) --> DepositService.deposit(userId, key, amount)
  1. idempotency.claim(key, fingerprint)   Completed -> replay 201 | InProgress -> 409 | Mismatch -> 422
  2. depositId = UUID.nameUUIDFromBytes("deposit:" + key)
  3. tx { wallets.openIfMissing(userId, now)                -- INSERT ... ON CONFLICT DO NOTHING
          w = wallets.get(userId).deposit(amount); wallets.save(w)
          ledger.append(LedgerEntry.deposit(depositId, ...)) }
       ledger PK violation (depositId exists) -> load that entry; same user/amount -> replay, else 422
       optimistic-lock conflict -> ConcurrentWalletUpdateException -> 409
  4. idempotency.complete(key, fingerprint, result)        -> 201 + Location /wallets/{userId}
  on any exception after 1: idempotency.release(key, fingerprint); rethrow
```
- Redis key `idem:wallet:{key}` (prefix differs from bet-service's `idem:{key}` on the shared Redis), same JSON shape and Lua compare-and-delete as bet-service D4; fingerprint = SHA-256 of `userId|amount(scale 2)`; TTLs 24 h / 30 s.
- Deterministic `depositId` gives the same DB backstop as bet-service's deterministic `betId` when a Redis claim is lost; the 201 body (`depositId`, `userId`, `amount`, `createdAt`) is fully rebuildable from the ledger row, so the replay is byte-identical.
- No `X-User-Id` header: the user is in the path; authorization is out of scope (architecture section 7).
- *Alternatives:* atomic `UPDATE ... SET available = available + :x` — no lost updates without 409s, but sidesteps the `@Version` invariant; retrying the conflict inside the service — that is the out-of-scope retry tuning; the client retries with the same key instead.

### D6. Reservation consumer

```
BetPlacedListener (group wallet-service, topic bet.placed) -> EventJson.read -> ReserveFundsService.reserve(betId, userId, stake)
tx {
  if ledger.hasReservation(betId)          -> return ALREADY_RESERVED      (duplicate delivery: no new outbox row)
  wallet = wallets.find(userId)            empty -> outcomes.rejected(betId, userId, stake, WALLET_NOT_FOUND)
  try  { wallets.save(wallet.reserve(stake)); ledger.append(reservation); outcomes.reserved(...) }
  catch InsufficientFundsException         -> outcomes.rejected(..., INSUFFICIENT_FUNDS)
}
```
- `FundsOutcomes` (port) → `OutboxFundsOutcomes` builds the contract event (random `eventId`, `occurredAt = clock.instant()`) and inserts a `PENDING` outbox row keyed by `betId`.
- Concurrency: `bet.placed` is keyed by `betId`, so two bets of one user can be processed in parallel on different partitions. The loser of the race fails with an optimistic-lock exception (or, for a concurrent duplicate, the unique index); the whole transaction rolls back, and `KafkaConsumerConfig`'s retry (2 × 1 s, as in bet-service) re-runs it against fresh state — which yields the "one reserved, one rejected" outcome of the spec.
- Unreadable payloads / contract violations: not retryable, logged with topic/partition/offset and skipped (same error handler as bet-service).
- Consumer settings: `auto-offset-reset: earliest`, concurrency 3, String deserializers.
- *Alternative:* `SELECT ... FOR UPDATE` on the wallet — no retries needed, but the invariant asks for optimistic locking; kept as a Stage 6 option if conflicts prove frequent.

### D7. wallet-service outbox relay and topics

- A copy of bet-service's `OutboxRelay`, `OutboxEntity`, repository (`lockPending` with `FOR UPDATE SKIP LOCKED`), `KafkaProducerConfig` (`acks=all`, idempotence, bounded timeouts) and `OutboxProperties` (`betstream.outbox.*`, same defaults).
- `KafkaTopicsConfig` creates `wallet.funds-reserved` and `wallet.funds-rejected` (3 partitions, RF 1).
- *Why copy, not share:* `common-events` must stay framework-free, and a shared Spring module for ~150 lines would add a module and couple the services' release cycles. Revisit if settlement-service (Stage 5) needs a third copy.

### D8. wallet-service web layer

- `POST /wallets/{userId}/deposits`: `@RequestHeader("Idempotency-Key") @NotBlank @Size(max=100)`, body `DepositRequest(@NotNull @Positive @Digits(integer=7, fraction=2) @DecimalMax("1000000.00") BigDecimal amount)`; 201 `DepositResponse(depositId, userId, amount, createdAt)` + `Location`.
- `GET /wallets/{userId}`: 200 `WalletResponse(userId, available, reserved)`, amounts scale 2.
- `ApiExceptionHandler` (problem details): validation / missing header / bad UUID → 400 with `errors`; `WalletNotFoundException` → 404; `RequestInProgressException` → 409 `reason: REQUEST_IN_PROGRESS`; `ConcurrentWalletUpdateException` → 409 `reason: CONCURRENT_UPDATE`; `IdempotencyKeyReusedException` → 422; `ServiceUnavailableException` (Redis) → 503.
- New dependencies in `wallet-service/pom.xml`: common-events, web, validation, springdoc, data-jpa, postgresql, flyway (+ postgresql module), data-redis, spring-kafka; tests: spring-boot-testcontainers, testcontainers postgresql/kafka/junit-jupiter, awaitility.

### D9. bet-service domain: decisions

```
BetStatus        PENDING, ACCEPTED, REJECTED
RejectionReason  INSUFFICIENT_FUNDS, WALLET_NOT_FOUND
Bet              + Optional<RejectionReason> rejectionReason
                 accept() -> Bet           PENDING -> ACCEPTED; ACCEPTED -> this (no change)
                 reject(reason) -> Bet     PENDING -> REJECTED; REJECTED -> this
                 otherwise BetAlreadyDecidedException(betId, current, requested)
```
- "Unchanged" is detected by the caller with `result == bet` (or a status comparison), so duplicates produce no write, no outbox row and no SSE event.
- `restore(...)` gains `rejectionReason`; the invariant `status == REJECTED ⇔ rejectionReason present` is checked in the constructor.

### D10. bet-service application and persistence

```
RecordFundsOutcomeService (port in RecordFundsOutcome)
  fundsReserved(betId) / fundsRejected(betId, reason):
    change = tx { bet = bets.findById(betId)  empty -> UnknownBetException (logged, skipped)
                  next = bet.accept() | bet.reject(reason)    BetAlreadyDecided -> log warn, return none
                  if next != bet: bets.updateStatus(next); if ACCEPTED: acceptedBets.record(next)
                  return next != bet ? next : none }
    change.ifPresent(notifier::statusChanged)          -- after commit
ports out: PlacedBets (+ updateStatus), AcceptedBets, BetStatusNotifier, Transactions
```
- `JpaPlacedBets.updateStatus` modifies the managed `BetEntity` loaded by `findById` in the same transaction; `@Version` guards against a concurrent decision.
- `AcceptedBets` → `OutboxAcceptedBets`: `BetAcceptedEventMapper` + outbox row (`aggregate_id = betId`, topic `bet.accepted`, key `matchId`). The existing relay publishes it unchanged.
- `V3__bet_decisions.sql`:
  ```sql
  ALTER TABLE bets DROP CONSTRAINT bets_status_check;
  ALTER TABLE bets ADD CONSTRAINT bets_status_check CHECK (status IN ('PENDING','ACCEPTED','REJECTED'));
  ALTER TABLE bets ADD COLUMN rejection_reason varchar(32)
      CONSTRAINT bets_rejection_reason_check CHECK (rejection_reason IN ('INSUFFICIENT_FUNDS','WALLET_NOT_FOUND'));
  ALTER TABLE bets ADD CONSTRAINT bets_reason_iff_rejected CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL));
  ```
- `FundsOutcomeListener` with two `@KafkaListener` methods (`wallet.funds-reserved`, `wallet.funds-rejected`), mapping the contract's `reason` string to `RejectionReason` in the adapter. `UnknownBetException` and `IllegalArgumentException` are non-retryable in `KafkaConsumerConfig`.
- `KafkaTopicsConfig` adds `bet.accepted` (3 partitions). bet-service does not create the wallet topics; with `missing-topics-fatal=false` (Spring default) its listeners wait until wallet-service creates them, so start-up order does not matter.
- `PlaceBetService` calls `notifier.statusChanged(bet)` after a new bet is stored (not on a replay).
- `BetResponse` gains `rejectionReason` (`@JsonInclude(NON_NULL)`), `status` schema lists the three values.

### D11. SSE: `GET /bets/stream`

- `adapters.inbound.web.stream.BetStreamController` returns an `SseEmitter` (timeout `betstream.stream.timeout`, default 30 min; browsers' `EventSource` reconnects on its own). Optional `@RequestParam UUID userId`.
- `SseBetStatusBroadcaster` implements the `BetStatusNotifier` port and keeps subscribers `(emitter, Optional<userId>)` in a `CopyOnWriteArrayList`; removes them on completion, timeout or send error.
- Sends never run on the caller's thread: `statusChanged` hands the event to a single-thread executor with a bounded queue (1000; on overflow the event is dropped and logged), so a slow client cannot delay a Kafka consumer or `POST /bets`, and exceptions never propagate.
- Event: `name = bet-status`, `id = betId`, `data = BetResponse` JSON. Heartbeat: `@Scheduled(fixedRateString = "${betstream.stream.heartbeat:15s}")` sends an SSE comment to every subscriber.
- It lives in `adapters.inbound.web` because it is part of the HTTP delivery mechanism even though it implements an outbound port (same as a WebSocket push adapter).
- *Alternatives:* Redis pub/sub fan-out for several instances — needed only with more than one bet-service instance (non-goal, see Risks); WebFlux `Flux` — would mix two web stacks in a servlet app.

### D12. Tests

| Level | Tests |
|---|---|
| common-events | three `*EventTest` classes; `EventJsonTest` round trips + documented samples; `FrameworkFreeClasspathTest` still green |
| wallet domain (unit) | `WalletTest`: open → 0/0; deposit adds to available only; reserve moves exact stake; reserve of exactly available → 0; insufficient → exception and unchanged wallet; invalid amounts (0, negative, 3 decimals, > 1 000 000.00) rejected; version carried. `LedgerEntryTest`: deposit without betId, reservation with betId, amount/scale rules |
| wallet application (unit, fakes) | `DepositServiceTest` (happy path one ledger row; replay; mismatch 422; in progress 409; conflict → release + 409; ledger-PK backstop → replay/422); `ReserveFundsServiceTest` (reserved: wallet + ledger + `reserved` outcome; insufficient; no wallet; duplicate → no-op; outcomes recorded inside the transaction) |
| wallet web (`@WebMvcTest`) | 201 + `Location`, every 400 case, 404, 409 ×2, 422, 503, GET 200 with scale 2 |
| wallet persistence (IT) | `WalletPersistenceIT`: Flyway V1; CHECKs reject negative balances and `DEPOSIT` with bet id; trigger rejects `UPDATE`/`DELETE` on `transactions`; second `RESERVE` for one bet rejected; stale `version` → optimistic-lock failure; `openIfMissing` twice → one row |
| wallet Redis (IT) | `RedisIdempotencyStoreIT` (claim/complete/replay/mismatch/release-only-own, `idem:wallet:` prefix) |
| wallet saga (IT) | `FundsReservationIT` (all containers; test acts as bet-service on Kafka): deposit via REST, publish `bet.placed` → `wallet.funds-reserved` keyed by `betId`, balances 70/30 and one `RESERVE` row; insufficient → `funds-rejected INSUFFICIENT_FUNDS`, balances unchanged; no wallet → `WALLET_NOT_FOUND`; same event twice → one reservation, one outcome message; two 60-bets on 100 → one reserved, one rejected; `not-json` skipped; concurrent deposits (spec "Lost update prevented") |
| wallet context (IT) | `ApplicationContextIT` replaces `ApplicationContextTest`: health UP, both topics with 3 partitions, `/v3/api-docs` lists both endpoints with headers and responses |
| bet domain/application (unit) | `BetTest` transitions (accept/reject from PENDING, repeat = same instance, contradicting → exception, reason invariant); `RecordFundsOutcomeServiceTest` (accepted → update + `bet.accepted` + notify; rejected → no `bet.accepted`; duplicate → nothing; unknown → exception; contradicting → nothing); `PlaceBetServiceTest` notifies on new bet, not on replay |
| bet web | `BetStreamControllerTest`/broadcaster unit tests (filter by user, removal on error, heartbeat, overflow drop); `BetQueryControllersTest` with `ACCEPTED`/`REJECTED` + `rejectionReason` |
| bet persistence (IT) | `BetPersistenceIT`: V3 applied; status/reason checks; `updateStatus` with stale version fails |
| bet saga (IT) | `BetSagaIT` (all containers; test acts as wallet-service on Kafka): place bet via REST → `bet.placed` read from Kafka → publish `WalletFundsReservedEvent` → `GET /bets/{id}` `ACCEPTED`, `bet.accepted` keyed by `matchId` with the bet's fields, outbox row `SENT`; rejected path → `REJECTED` + reason, no `bet.accepted`; duplicate funds-reserved → still one `bet.accepted` row; contradicting outcome ignored; SSE client (`java.net.http` reading the stream) receives `PENDING` then `ACCEPTED` for its user and nothing for another user; `@MockitoSpyBean` on the outbox repository failing → bet stays `PENDING` |

- Per-service ITs simulate the other service with the real `common-events` types and `EventJson`, so a contract mismatch between producer and consumer fails at compile time or in one of the two ITs.
- Both ITs share the pattern of bet-service's `TestcontainersConfiguration`; each service declares the topics it consumes but does not create in production (wallet: `bet.placed`; bet: `wallet.funds-*`).

### D13. Configuration

| Property | Service | Default |
|---|---|---|
| `spring.datasource.url` | wallet | `jdbc:postgresql://localhost:5432/wallet_db` (user/password `wallet`) |
| `spring.kafka.consumer.group-id` | wallet | `wallet-service` |
| `betstream.wallet.idempotency.ttl` / `in-progress-ttl` | wallet | 24h / 30s |
| `betstream.outbox.enabled` / `poll-interval` / `batch-size` / `send-timeout` | wallet | true / 500ms / 100 / 5s |
| `betstream.stream.timeout` | bet | 30m |
| `betstream.stream.heartbeat` | bet | 15s |

## Risks / Trade-offs

- [No `processed_events` (invariant 4 deferred to Stage 6): a `bet.placed` redelivered after a rejection, once the user has deposited, reserves the stake of a bet bet-service already `REJECTED`; the money stays reserved] → redelivery happens only after a crash/rebalance between processing and offset commit; bet-service logs the contradicting outcome with the bet id, which makes it traceable; Stage 6's `processed_events` closes it. A duplicate after a *reservation* is already safe (ledger unique index).
- [A duplicate `bet.placed` after a rejection writes a second `funds-rejected`] → harmless: bet-service treats it as a repeat.
- [Optimistic-lock conflicts exhaust the 2 retries under heavy concurrent betting by one user → the record is skipped and the bet stays `PENDING`] → logged with offset; Stage 6 adds DLT and retry tuning; k6 in Stage 8 measures it.
- [Deposits under contention answer 409] → documented in OpenAPI; retry with the same key is safe.
- [SSE broadcaster is per instance: with several bet-service instances a client misses changes handled by another instance] → single instance in Compose; Redis pub/sub fan-out noted as the follow-up.
- [Outbox relay code duplicated in two services] → small and stable; extract when a third copy appears.
- [`reserved` only grows in this stage] → Stage 5 releases or consumes reservations on `bet.settled`.
- [Per-service ITs cannot catch a wrong topic subscription that both sides get wrong identically] → topic names come from the shared `Topics` constants; the manual Compose check (tasks) runs both services together.

## Migration Plan

- wallet-service applies `V1` against the existing, empty `wallet_db` on first start; bet-service applies `V3` to `bet_db` (existing `PENDING` bets stay valid). Both create their topics at start; no Compose changes.
- Bets placed before this change stay `PENDING` unless their `bet.placed` is still unconsumed (wallet-service's group starts from `earliest`, so after `docker compose down -v` there are none; with existing data they will be processed once wallet-service starts).
- Rollback: revert the commit; drop `wallet_db` tables (or `docker compose down -v`); in `bet_db`, revert V3 only if no bet left `PENDING`.
