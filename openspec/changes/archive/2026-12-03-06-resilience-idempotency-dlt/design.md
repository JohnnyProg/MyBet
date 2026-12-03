# Design: 06-resilience-idempotency-dlt (Stage 6)

## Context

Stages 3–5 built the saga with a transactional outbox in every service and business-level repeat guards (ledger unique indexes per bet, forward-only bet/match statuses, settlement-once per bet, Redis version CAS for odds). Consumers use a `DefaultErrorHandler` with `FixedBackOff(1s, 2)` that **logs and skips** what still fails. Wallet optimistic-lock conflicts (`ConcurrentWalletUpdateException`, raised by `JpaWallets.save`) are retried only by that Kafka handler; deposits answer 409. Redis failures already map to `ServiceUnavailableException` → 503 in bet-service, but Lettuce's default 60 s command timeout makes an unreachable Redis hang requests instead of failing fast.

Constraints: hexagonal layout (`application` is framework-free plain Java, wired in `config.ApplicationConfig`; ArchUnit enforces it), database per service, `common-events` is framework-free and its contracts do not change here (every event already carries `eventId`).

## Goals / Non-Goals

**Goals**
- One uniform idempotency mechanism (`processed_events`) committed atomically with each consumer's business change.
- Every consumer: exponential backoff, then `<topic>.DLT`; permanent errors straight to DLT.
- Bounded, jittered optimistic-lock retries inside wallet-service.
- Explicit, fast fail-closed behaviour on Redis outage, documented.
- Testcontainers proof of the five critical scenarios (plus Redis outage).

**Non-Goals**
- Retention/cleanup of `processed_events` (rows are 24 bytes; a scheduled purge older than Kafka retention is a later concern).
- DLT replay tooling, alerting/metrics on DLT (Stage 7 dashboards).
- Changing event contracts or adding a DB fallback for odds.

## Decisions

### D1. Contracts — no changes to `common-events`
All consumed events (`MatchEvent`, `OddsUpdatedEvent`, `BetPlacedEvent`, `WalletFundsReservedEvent`, `WalletFundsRejectedEvent`, `BetAcceptedEvent`, `BetSettledEvent`) already carry a non-null `eventId`, and outbox records reuse it as their id, so a re-published outbox record keeps its `eventId`. Only a new *convention* is added: DLT topic name = `<topic>.DLT`. It is a constant computed in each service's Kafka config (`topic + ".DLT"`), not added to `Topics`, because DLTs are an operational artefact, not a contract between services.

### D2. `processed_events` schema (Flyway, one per DB)
```sql
CREATE TABLE processed_events (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL DEFAULT now()
);
```
`bet_db` V5, `wallet_db` V3, `settlement_db` V2. No consumer column: within one database event ids are unique across topics (random UUIDs per event), and every service consumes each topic with a single group.

### D3. `ProcessedEvents` outbound port, recorded by the use case inside its own transaction
Per service: `application.port.out.ProcessedEvents { boolean markProcessed(UUID eventId); }` — returns `true` the first time, `false` for an already recorded id. Adapter `adapters.outbound.persistence.JdbcProcessedEvents` runs
`INSERT INTO processed_events (event_id, processed_at) VALUES (?, ?) ON CONFLICT (event_id) DO NOTHING` via `JdbcTemplate` and returns `updated == 1`. It is annotated `@Transactional(propagation = MANDATORY)`, so calling it outside a transaction is a bug that fails loudly. `JpaTransactionManager` exposes its connection to `JdbcTemplate`, so the insert is in the same transaction as the JPA writes.

Concurrent copies: the second `INSERT` blocks on the primary-key index until the first transaction ends; after a commit it inserts nothing (`false` → duplicate path), after a rollback it inserts and proceeds. No exception, no rollback-only marking.

Why in the use case (passing `eventId` in) and not a generic wrapper around the listener: several use cases do work **after** their commit (SSE notifications, the leaderboard update in `RecordSettlementService`). An outer wrapper transaction would make those run before the commit, and its "skip whole call on duplicate" would break the existing leaderboard self-healing (a retry after a post-commit leaderboard failure must still reach the idempotent `recordWin`). So every consuming use case gets `UUID eventId` as its first parameter and calls `markProcessed` as the first statement inside its transaction:

| Service | Use case (port in) | Duplicate path |
|---|---|---|
| wallet | `ReserveFunds.reserve(eventId, betId, userId, stake)` | `Outcome.DUPLICATE_EVENT`, nothing written |
| wallet | `SettleFunds.settle(eventId, betId, userId, result, payout)` | `Outcome.DUPLICATE_EVENT` |
| bet | `RecordFundsOutcome.fundsReserved/fundsRejected(eventId, …)` | no change, no notification |
| bet | `RecordSettlement.settled(eventId, …)` | no change, no notification; for a `WON` bet the idempotent leaderboard heal still runs |
| bet | `RecordMatchEvent.record(eventId, snapshot)` | `false`; the service gains a `Transactions` dependency |
| bet | `UpdateOdds.update(eventId, odds)` | `false`; see D4 |
| settlement | `RecordAcceptedBet.accepted(eventId, bet)` | `Outcome.DUPLICATE_EVENT` |
| settlement | `SettleMatch.finished(eventId, matchId, result)` | `Result` with `duplicate = true`, 0 settled |

settlement-service's `CREATED`/`STARTED` match events are filtered in the listener and never reach a use case: nothing to record. Existing business guards (`hasReservation`, `hasSettlement`, forward-only statuses, unique indexes) stay unchanged — they still protect against the same logical event re-sent with a different `eventId`.

In-memory fakes (`InMemoryProcessedEvents`) take part in `InMemoryTransactions` snapshots so unit tests see rollbacks.

### D4. `odds.updated` in a DB transaction around the Redis CAS
`UpdateOddsService.update(eventId, odds)` runs `transactions.inTransaction(() -> markProcessed && cache.saveIfNewer(odds))`. If Redis throws, the transaction rolls back and the event is retried/dead-lettered; if the commit fails after Redis was written, the redelivery repeats a CAS that is a no-op. The version CAS remains the reorder guard. The ArchUnit rule "odds use cases never touch the database" is about `MatchRepository`/JPA/JDBC types; `UpdateOddsService` depends only on the `ProcessedEvents` and `Transactions` ports, so the rule holds; `GetOddsService` (read path) is unchanged. Cost: one tiny insert per odds tick — acceptable at simulator rates.

### D5. Consumer error handling: exponential backoff + DLT (all three services)
Each service's `KafkaConsumerConfig` builds:
```java
var recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
        (record, ex) -> new TopicPartition(record.topic() + ".DLT", -1));   // broker picks partition by key
var backOff = new ExponentialBackOffWithMaxRetries(props.maxRetries());   // initial, multiplier, maxInterval from props
var handler = new DefaultErrorHandler(recoverer, backOff);
handler.addNotRetryableExceptions(EventSerializationException.class, IllegalArgumentException.class,
        /* bet */ UnknownBetException.class  /* wallet */ NoReservationException.class);
```
- Properties `betstream.kafka.consumer.retry.{max-retries=3, initial-interval=500ms, multiplier=2.0, max-interval=5s}` (record `ConsumerRetryProperties` per service). Worst case ≈ 0.5+1+2 s per poison pill — well under `max.poll.interval.ms`.
- Negative partition → the producer partitions by the original key, so a DLT needs no particular partition count. DLT topics are declared as `NewTopic` beans (3 partitions, 1 replica, like the others) for every topic the service consumes; two services declaring the same DLT (e.g. `match.events.DLT`) is idempotent for `KafkaAdmin`. Spring's standard `kafka_dlt-*` headers (original topic/partition/offset/consumer group, exception class/message/stacktrace) identify which service failed.
- The DLT producer is Boot's `KafkaTemplate` (String/String, the outbox producer settings: acks=all, idempotent, 5 s delivery timeout). If publishing to the DLT fails, the recoverer throws and the record is retried again — nothing is lost.
- "Log and skip" disappears; the handler still logs at ERROR when a record is dead-lettered (recoverer wrapped to log first).

### D6. Optimistic-lock retry in wallet-service (Spring Retry)
`@Version` is already present on `WalletEntity` and `BetEntity` (verified); `JpaWallets.save` translates both the pre-check and the flush failure into `ConcurrentWalletUpdateException`.

Add `org.springframework.retry:spring-retry` (Boot-managed; programmatic `RetryTemplate`, no AOP). `config.WalletRetryConfig` defines a `RetryTemplate` bean "walletConflictRetry": max 5 attempts, `ExponentialRandomBackOffPolicy` (initial 20 ms, ×2, max 500 ms) — jitter spreads competing reservations so they don't re-collide; retry on `ConcurrentWalletUpdateException` and `OptimisticLockingFailureException`, nothing else. Properties `betstream.wallet.conflict-retry.{max-attempts, initial-interval, multiplier, max-interval}`.

Placement: `ApplicationConfig` exposes the **port** beans (`ReserveFunds`, `SettleFunds`, `Deposit`) as retrying decorators (`config.Retrying*` small classes) around the plain services. Each attempt is a whole call → a fresh transaction (the use case opens its own), so retries see current balances and the `processed_events` insert is part of each attempt. Application layer stays framework-free. Exhausted retries: Kafka path falls through to D5 (backoff, then DLT); deposit path answers 409 as before.

`CHECK (available >= 0)` remains the last line of defence; the domain's `InsufficientFundsException` turns would-be overdrafts into rejections.

### D7. Redis outage: fail closed, fast (no DB fallback)
Choice: **fail closed with 503** for `POST /bets` and `GET /matches/{id}/odds`, rather than falling back to last known odds in `bet_db`.
- `POST /bets` cannot be safe without Redis regardless of odds: rate limiting and the `Idempotency-Key` claim live there. Accepting a bet at a possibly stale price is exactly the money-losing case the system exists to avoid; the 409-on-changed-odds guarantee would silently weaken.
- A DB copy of odds would need a second write path on every tick and a staleness policy, and it contradicts the live-odds rule "odds read path never touches the database" (ArchUnit-enforced).
- Trade-off: availability of betting depends on Redis. Mitigation: fast failure + `Retry-After: 1` so clients back off, automatic recovery without restart (Lettuce reconnects), and Redis is a single cheap dependency that can be made HA (Sentinel) in production.

Implementation: `spring.data.redis.timeout: 2s` and `connect-timeout: 2s` (bet- and wallet-service), `Retry-After` header on the bet-service 503 handler (wallet's 503 handler likewise). Documented in new `docs/DESIGN_DECISIONS.md`, linked from README (the architecture doc asks for "Opisz ten wybór w README").

### D8. Resilience Testcontainers suite
| Test | Where | How |
|---|---|---|
| Duplicate `BetSettledEvent` doesn't double payout | wallet `ResilienceIT` | reserve via `bet.placed`, publish identical `bet.settled` (same `eventId`) twice, assert balances, one `PAYOUT`, one `processed_events` row |
| Duplicate `BetPlacedEvent` doesn't reserve twice | wallet `ResilienceIT` | publish the same event twice, assert one `RESERVE`, one outcome on Kafka |
| Parallel bets on one wallet never < 0 | wallet `ResilienceIT` | wallet 100, 10 × stake 30 published concurrently from 10 threads (different keys → all 3 partitions → 3 consumer threads in parallel) **and** 10 direct concurrent `ReserveFunds` calls from a thread pool; a sampler thread reads `min(available)` throughout; assert 3 reserved / 7 rejected, available 10.00, min ≥ 0. This is the wallet half of "parallel `POST /bets`": every POST produces exactly such a `bet.placed`; the contention happens in wallet-service. |
| Kafka outage doesn't lose the bet | bet `KafkaOutageIT` | `docker pause` the Kafka container, `POST /bets` → 202, outbox `PENDING`, `unpause`, await `bet.placed` on Kafka and outbox `SENT`. Pause (not stop) keeps the mapped port, which models a network outage. `@DirtiesContext` isolates the context. |
| Poison pill → `*.DLT` after retries | wallet `ResilienceIT` | spy the outbox repository to throw for one bet on every attempt; assert the message appears on `bet.placed.DLT` with `kafka_dlt-original-topic` header, attempts = 1 + max-retries, nothing in `wallet_db` (no reservation, no `processed_events` row); next message processed |
| Redis outage fail-closed | bet `RedisOutageIT` | pause Redis: `POST /bets` → 503 + `Retry-After` in < 5 s, no bet row; `GET /odds` 503; unpause → 202 |

Existing "malformed payload is skipped" ITs in all three services change to assert the DLT. Tests set `betstream.kafka.consumer.retry.initial-interval=100ms` etc. to stay fast.

## Risks / Trade-offs

- **Partition stall during backoff** → bounded (~3.5 s worst case per record) and configurable.
- **`processed_events` growth** → unbounded for now (Non-Goal); index-only PK inserts stay cheap; purge job later.
- **Odds events to DLT during Redis outage** → acceptable: newer versions supersede them; DLT documents the gap.
- **Shared DLT topics across services** (`match.events.DLT`, `bet.settled.DLT`) → disambiguated by the `kafka_dlt-original-consumer-group` header.
- **Pausing containers in tests** affects the cached Spring context → those ITs use `@DirtiesContext` and run against their own containers.
- **Signature changes of use cases** ripple through unit tests → mechanical, done per service.

## Migration Plan

Flyway migrations are additive; existing events in topics have `eventId`s, so on deploy the first delivery of each is recorded normally. Rollback = redeploy previous version (the extra table is ignored). DLT topics are created on startup.
