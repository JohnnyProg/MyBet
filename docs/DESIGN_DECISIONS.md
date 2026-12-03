# Design decisions: fault tolerance (Stage 6)

This page explains how BetStream behaves when things fail: events delivered twice, two bets racing for
one wallet, a message no consumer can process, Kafka or Redis going away. The earlier decisions (outbox,
saga, ledger, payouts) are summarised in the README's [Design decisions](../README.md#design-decisions).

## 1. Redis unavailable: fail closed (`503`), no database fallback

**Decision.** When Redis cannot be reached, bet-service refuses both `POST /bets` and
`GET /matches/{id}/odds` with `503 Service Unavailable`, a problem-details body and `Retry-After: 1`.
Nothing is stored. Redis commands time out after 2 s (`spring.data.redis.timeout`), so the refusal
comes at once instead of after Lettuce's default minute. When Redis is back, requests succeed again
without a restart, and a refused request can be retried with the same `Idempotency-Key`.
wallet-service does the same for deposits; reading bets, wallets and the match list (PostgreSQL)
keeps working.

**The alternative we rejected:** keep the last known odds in `bet_db` and fall back to them.

| | Fail closed (chosen) | Fallback to last odds in `bet_db` |
|---|---|---|
| Wrong price accepted | Never | Possible: odds change every few seconds, and a stale copy cannot know it is stale |
| Duplicate bet on double click | Never (deterministic `betId` + primary key) | Same, but the rate limit and the idempotency claim are gone too, since they also live in Redis |
| Betting available during a Redis outage | No | Partly |
| Extra moving parts | None | A second write path for every odds tick, a staleness policy, and the odds read path touches the database |

The main reason is that a bet is a promise of money at a price. Accepting a bet at a price the house
no longer offers loses money, while a short `503` only delays a bet. Also, a database fallback for
odds would not be enough to accept bets safely, because the rate limit and the `Idempotency-Key` claim
live in Redis too. So the fallback would bring back only part of the guarantees, at the cost of a
second odds store. The ArchUnit rule "odds use cases never touch the database" stays in force.

**Cost and mitigation.** Taking bets depends on Redis being available. That is acceptable because Redis is one small,
cheap dependency that can be made highly available (Sentinel or a managed service) in production.
The `Retry-After` header tells clients when to retry, and recovery is automatic.

## 2. Idempotent consumers: `processed_events` in the same transaction

Each service database (`bet_db`, `wallet_db`, `settlement_db`) has
`processed_events (event_id uuid PRIMARY KEY, processed_at timestamptz)`. Every consumer records the
event's `eventId` as the **first statement of the transaction that applies it**
(`INSERT … ON CONFLICT DO NOTHING`). If the insert writes nothing, the event was processed before, and
the use case returns without changing anything: no balance change, no outbox record, no SSE notification.

- **Atomic.** The record and the business change commit together. If processing fails, both roll
  back, and the redelivered event is processed again.
- **Concurrent copies.** Two copies of one event processed at the same time: the second insert waits
  on the primary key until the first transaction ends, then writes nothing. It never raises an error, so
  the transaction stays usable.
- **Why the use case records it and not a wrapper around the listener.** Some use cases do work after
  their commit (SSE notifications, the leaderboard). A wrapper transaction would run that work before
  the commit. bet-service's settlement also needs to continue on a duplicate: if the leaderboard update
  failed after the first commit, the redelivered `bet.settled` still counts the win. The leaderboard
  counts each bet once, so this is safe.
- **`odds.updated`** writes only to Redis, but it is recorded too. The transaction wraps the Redis
  compare-and-set, so a failed write rolls the record back and the event is retried.
- **The old business guards stay** (one `RESERVE` per bet, bets leave `PENDING` once, settlement
  primary keys). They protect against the same logical event sent again with a *new* `eventId`.
- This closes the gap noted in Stage 5: a redelivered `bet.placed` for a rejected bet can no longer
  reserve money after the user has deposited.
- Retention is not handled yet. The table grows by one small row per event. A purge of rows older
  than Kafka's retention period is a later concern.

## 3. Retries with exponential backoff, then a dead-letter topic

Every listener in bet-, wallet- and settlement-service uses a `DefaultErrorHandler` with
`ExponentialBackOffWithMaxRetries` and a `DeadLetterPublishingRecoverer`:

- A failing record is retried `betstream.kafka.consumer.retry.max-retries` times (default 3), with
  pauses of 500 ms, 1 s and 2 s (capped at 5 s). It is then published to **`<topic>.DLT`** with its
  original key and payload, plus Spring's `kafka_dlt-*` headers: original topic, partition, offset,
  consumer group and exception. After that the record is skipped, so it never blocks its partition.
- Errors that a retry cannot fix go to the DLT at once: unreadable or contract-violating payloads,
  an outcome for a bet bet-service does not know, and a settlement for a bet whose stake was never
  reserved.
- A record that is dead-lettered changes nothing. Its transaction rolled back, and its `eventId` is
  not in `processed_events`, so it can be replayed later.
- `match.events.DLT` and `bet.settled.DLT` are shared by two consumer groups. The
  `kafka_dlt-original-consumer-group` header tells which service failed. Each service creates the
  DLTs of the topics it consumes.
- If publishing to the DLT fails (for example, Kafka is down), the record is retried again, so it is
  never lost.

## 4. Optimistic locking with bounded retries (wallet-service)

`wallets.version` (`@Version`) makes a concurrent change of the same wallet fail instead of overwriting
another change. `CHECK (available >= 0)` is the last line of defence. Reservations, settlements and
deposits are each wrapped in a Spring Retry `RetryTemplate` that repeats the **whole use-case call**,
so every attempt runs in a new transaction that reads the current balances. It retries only on
`ConcurrentWalletUpdateException` and `OptimisticLockingFailureException`, up to 5 attempts, with
exponential backoff and random jitter (20 ms × 2, capped at 500 ms). The jitter keeps competing bets
from colliding again in lockstep.

A rejected bet does not change the wallet. So with *n* concurrent operations on one wallet, each one
loses at most *n − 1* conflicts, and 5 attempts are enough for the 3 Kafka consumer threads. Only when
every attempt loses does the deposit answer `409`, or the event fall through to the Kafka retries and
then the DLT.

## 5. Kafka outage

The transactional outbox (Stage 3) already means that business writes never wait for Kafka.
`POST /bets` answers `202` while the broker is unreachable. The outbox record stays `PENDING`, and the
relay publishes it once the broker is back. `KafkaOutageIT` proves this by pausing the broker container
during a bet.

## Proof: the resilience test suite

| Scenario | Test |
|---|---|
| Duplicate `BetSettledEvent` does not double the payout | `wallet-service` `ResilienceIT.duplicateBetSettledEventDoesNotDoubleThePayout` |
| Duplicate `BetPlacedEvent` does not reserve funds twice | `ResilienceIT.duplicateBetPlacedEventDoesNotReserveFundsTwice` |
| Parallel bets on one wallet never take `available` below 0 | `ResilienceIT.parallelBetsOnOneWalletNeverOverdrawIt`, `…concurrentReservationsAreRetriedAndNeverOverdraw` |
| A Kafka outage while placing a bet does not lose it | `bet-service` `KafkaOutageIT` |
| A poison pill goes to `*.DLT` after the configured retries | `ResilienceIT.poisonPillMovesToTheDeadLetterTopicAfterTheConfiguredRetries` |
| A Redis outage fails closed, fast, and recovers | `bet-service` `RedisOutageIT` |
