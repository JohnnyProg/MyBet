# Proposal

Implements **Stage 6** of `docs/ARCHITECTURE.md` ("Odporność: processed_events, DLT, optimistic locking, testy Testcontainers").

## Why

The saga already survives most duplicates through business-level guards (ledger unique indexes, forward-only statuses), but every consumer re-derives "have I seen this?" differently, unprocessable messages are only logged and dropped, wallet conflicts depend on the Kafka error handler retrying blindly, and the Redis-outage behaviour is implicit. Stage 6 makes fault tolerance a uniform, tested property: one idempotency mechanism per database, a dead-letter path for every consumer, bounded optimistic-lock retries, and Testcontainers proof for the scenarios that would lose or duplicate money.

## What Changes

- **processed_events** table (Flyway) in `bet_db`, `wallet_db` and `settlement_db`. Every consumer that mutates a database records the event's `eventId` in the **same transaction** as its business change; a second delivery of the same `eventId` changes nothing (no balance change, no outbox record, no status change, no SSE notification). Existing business guards stay as a second line of defence.
- `odds.updated` (bet-service) also records its `eventId` in `bet_db`, in a transaction wrapping the Redis version compare-and-set: a failed Redis write rolls the record back, so the event is retried; the version CAS stays as the guard against reordering.
- Events a consumer ignores by type (settlement-service's `CREATED`/`STARTED` match events) write nothing and are not recorded.
- **Dead-letter topics**: every listener in bet-, wallet- and settlement-service uses a `DefaultErrorHandler` with **exponential backoff** and a `DeadLetterPublishingRecoverer` publishing to `<topic>.DLT` (with Spring's exception headers). Unreadable/contract-violating payloads and permanently invalid events go to the DLT at once; transient failures go after the configured retries. "Log and skip" is removed. **BREAKING** (operational): skipped messages are no longer dropped silently but land on `*.DLT` topics, which the services create.
- **Optimistic locking retries** in wallet-service: reservations, settlements and deposits retry on `ConcurrentWalletUpdateException` / `OptimisticLockingFailureException` with bounded exponential backoff (Spring Retry). A deposit answers 409 only after retries are exhausted. `@Version` on `wallets` and `bets` is verified.
- **Redis fail-closed** made explicit: `POST /bets` and `GET /matches/{id}/odds` answer `503` with `Retry-After` when Redis is unreachable, failing fast (bounded Redis command timeout) instead of hanging; no bet is stored. Trade-off documented in a new `docs/DESIGN_DECISIONS.md`.
- **Resilience Testcontainers suite**: duplicate `BetSettledEvent` doesn't double the payout; duplicate `BetPlacedEvent` doesn't reserve twice; parallel bets on one wallet never take `available` below 0; Kafka outage while placing a bet doesn't lose it (outbox delivers after recovery); poison pill moves to `*.DLT` after the configured retries; Redis outage is fail-closed.

Out of scope: OpenTelemetry/Grafana/Tempo, k6, React UI, retention/cleanup of `processed_events`, DLT replay tooling.

## Capabilities

### New Capabilities
- `event-consumption`: how every service consumes Kafka events: idempotency through `processed_events`, retry with exponential backoff, dead-letter topics, and which failures are retried.

### Modified Capabilities
- `funds-reservation`: unprocessable `bet.placed` goes to `bet.placed.DLT`; concurrent reservations are retried by wallet-service itself; duplicate events identified by `eventId`.
- `funds-settlement`: settlement without reservation goes to the DLT; duplicate `bet.settled` identified by `eventId`; conflict retry bounded.
- `wallet`: concurrent deposits are retried server-side before 409.
- `bet-acceptance`: unknown/unreadable wallet outcomes go to the DLT instead of being skipped.
- `bet-outcome`: unknown bet on `bet.settled` goes to the DLT.
- `match-catalog`: faulty match events go to the DLT.
- `bet-placement`: Redis outage answered fast with `503` + `Retry-After`.
- `live-odds`: odds read answers `503` + `Retry-After` when Redis is down (no database fallback); odds updates are recorded in `processed_events`.
- `outbox-relay`: a Kafka outage does not lose pending records; they are delivered after recovery.

## Impact

- **Code**: all Kafka listeners and use cases that consume events in bet-, wallet- and settlement-service (use-case signatures gain an `eventId`), new `ProcessedEvents` port + JDBC adapter per service, `KafkaConsumerConfig` and `KafkaTopicsConfig` per service, wallet-service retry wiring, bet-service exception handler (Retry-After) and Redis timeouts.
- **Database**: new Flyway migrations `V5` (bet_db), `V3` (wallet_db), `V2` (settlement_db).
- **Kafka**: new topics `match.events.DLT`, `bet.placed.DLT`, `wallet.funds-reserved.DLT`, `wallet.funds-rejected.DLT`, `bet.accepted.DLT`, `bet.settled.DLT` (`odds.updated.DLT` too, for odds events failing after retries).
- **Dependencies**: `org.springframework.retry:spring-retry` (managed by Spring Boot) in wallet-service.
- **Contracts**: no change to `common-events` payloads; consumers rely on the existing `eventId` of every event.
- **Docs**: new `docs/DESIGN_DECISIONS.md`, README link.
