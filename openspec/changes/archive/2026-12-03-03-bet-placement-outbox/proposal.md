# Proposal

## Why

Implements **Stage 3** of `docs/ARCHITECTURE.md` (section 9: "Stawianie zakładów: idempotencja, rate limit, outbox"). After Stage 2 bet-service knows matches and live odds but nobody can bet. Stage 3 adds the first money-relevant write: placing a bet at the odds the user saw, safely against double clicks, client retries, odds changing mid-request and Kafka being unavailable at the moment of the write. It produces `bet.placed`, which Stage 4 (wallet-service, funds reservation saga) consumes.

## What Changes

- **common-events (contract first):** new immutable record `BetPlacedEvent` (`eventId`, `betId`, `userId`, `matchId`, `selection`, `stake`, `odds`, `occurredAt`) with validation and JSON serialization tests; topic constant `bet.placed`, keyed by `betId`.
- **bet-service, persistence:** Flyway migrations in `bet_db` for `bets` and `outbox`.
- **bet-service, `POST /bets`:** user identified by the `X-User-Id` header (simplified auth); requires an `Idempotency-Key` header and body `{matchId, selection, stake, expectedOdds}`.
  - Per-user rate limit in Redis; over the limit → `429 Too Many Requests`.
  - Idempotency in Redis (`idem:{key}`): a repeated request returns the original `202` response and never creates a second bet.
  - Validation: match must be known and not `FINISHED`; cached odds for the selection must equal `expectedOdds`; otherwise `409 Conflict` carrying the current odds.
  - One database transaction stores the bet (`PENDING`) and a `bet.placed` outbox row; response `202 Accepted` with `betId`.
- **bet-service, outbox relay:** a scheduled poller publishes pending outbox rows to Kafka `bet.placed` (key `betId`) and marks them sent; rows stay pending while Kafka is unavailable and are delivered later (at-least-once).
- **bet-service, reads:** `GET /bets/{id}` and `GET /users/{id}/bets`.
- **Tests:** unit tests for domain rules and placement validation; Testcontainers integration tests for duplicate requests with one `Idempotency-Key`, bet + outbox atomicity, and relay delivery to Kafka.
- **Docs:** README section on placing bets and on the "Redis unavailable → reject bets" choice.

**Out of scope:** wallet-service consumption of `bet.placed`, `wallet.funds-reserved` / `wallet.funds-rejected`, bet status changes after `PENDING`, `bet.accepted`, settlement-service, SSE `/bets/stream`, `processed_events`, DLT, outbox cleanup/retention.

## Capabilities

### New Capabilities
- `bet-placement`: placing a bet through `POST /bets` — identification, request validation, rate limiting, HTTP idempotency, odds/match checks, and the atomic write of bet plus outbox record.
- `outbox-relay`: delivery of bet-service's outbox records to Kafka — polling, ordering, keys, marking as sent, at-least-once behaviour while Kafka is unavailable.
- `bet-history`: reading placed bets — `GET /bets/{id}` and `GET /users/{id}/bets`.

### Modified Capabilities
- `event-contracts`: adds the `BetPlacedEvent` contract and the `bet.placed` topic with its `betId` key; the existing "Topics and message keys" and "JSON wire format" requirements are extended to cover it.

## Impact

- **Code:** `common-events` (`BetPlacedEvent`, `Topics`); `bet-service` domain (`Bet`, `BetStatus`, placement rules), application (place-bet and bet-query use cases, ports for rate limiting, idempotency and bet/outbox storage), adapters (web controller, Redis rate limiter and idempotency store, JPA bets/outbox, Kafka relay), config (`@EnableScheduling`, Kafka producer, `bet.placed` topic).
- **Database:** `bet_db` gains `bets` and `outbox` (migration `V2`); no changes to `matches`.
- **Kafka:** new topic `bet.placed` (3 partitions), created by bet-service as its producer; bet-service becomes a producer (idempotent producer, `acks=all`).
- **Redis:** new key families `rl:bets:{userId}:{second}` and `idem:{key}`.
- **API:** new endpoints `POST /bets`, `GET /bets/{id}`, `GET /users/{id}/bets`, documented in OpenAPI.
- **Dependencies:** `spring-boot-starter-validation` in bet-service (Bean Validation of the request body). No new infrastructure.
