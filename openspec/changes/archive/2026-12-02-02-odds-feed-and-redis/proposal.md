# Proposal

## Why

This change implements **Stage 2** of the roadmap in `docs/ARCHITECTURE.md` ("odds-feed i bet-service: mecze, kursy w Redis, GET kursów"). Stage 1 left the services as empty skeletons. Before bets can be placed (Stage 3), the system needs matches that move through their lifecycle, odds that change live, and a bet-service that knows both. Its odds view must stay correct even when Kafka redelivers or reorders events.

## What Changes

- **common-events (contract first):** immutable records `MatchEvent` (CREATED / STARTED / FINISHED, carrying the match snapshot and, when finished, the result) and `OddsUpdatedEvent` (eventId, matchId, market `1X2`, odds for `1`/`X`/`2`, version, occurredAt). Also the shared JSON format for both, with serialization round-trip tests. These are the first Kafka contracts in the project.
- **odds-feed:** a match simulator. It keeps a configurable number of sample matches alive, moves each through CREATED → STARTED → FINISHED with a random result `1`/`X`/`2`, and publishes new odds every few seconds with a strictly increasing version per match. Events go to `match.events` and `odds.updated` with `matchId` as the message key. odds-feed creates both topics, because the local broker never auto-creates topics.
- **bet-service** (hexagonal: domain / application / adapters):
  - consumes `match.events` and keeps match state in `bet_db` (`matches` table, Flyway migration); status only moves forward;
  - consumes `odds.updated` and caches odds and version in Redis under `odds:{matchId}`; an atomic Lua check-and-set ignores any update whose version is less than or equal to the stored one;
  - `GET /matches` (from `bet_db`) and `GET /matches/{id}/odds` (from Redis only, no database query; `404` if no odds), documented with OpenAPI / Swagger UI.
- **Tests:** unit tests for the domain rules (version ordering, match lifecycle, odds simulation) and Testcontainers integration tests (Kafka, PostgreSQL, Redis), including an end-to-end flow from a Kafka event to `GET /matches/{id}/odds`.
- **Build rule change:** `odds-feed` and `bet-service` now need infrastructure. Their application-context tests run against Testcontainers instead of with no infrastructure, and running them locally requires the Compose stack. `wallet-service` and `settlement-service` are unchanged.
- README: how to run the two services against the local stack and where to find Swagger UI.

Out of scope (Stage 3+): `POST /bets`, rate limiting, `Idempotency-Key`, outbox, `processed_events`, DLT, `wallet-service`, `settlement-service`, OpenTelemetry/Grafana.

## Capabilities

### New Capabilities
- `event-contracts`: Kafka event contracts shared through `common-events`: topic names, message keys, payload fields, the JSON wire format and its compatibility rules. Starts with `match.events` and `odds.updated`; later stages add their events here.
- `odds-feed`: The simulated data provider: match lifecycle, odds generation, per-match versioning, and what it publishes to Kafka.
- `match-catalog`: bet-service's view of matches: how it builds match state from `match.events` and serves `GET /matches`.
- `live-odds`: bet-service's live odds: the Redis cache built from `odds.updated`, the out-of-order protection, and `GET /matches/{id}/odds`.

### Modified Capabilities
- `build-system`: "Service modules are bootable applications" and "Services run locally on fixed ports" change. Services that use infrastructure test their context against Testcontainers and report `UP` only when the local stack is running.

## Impact

- **Code:** `common-events` (first real classes, Jackson dependency); `odds-feed` (Spring Kafka producer, scheduler); `bet-service` (Spring Kafka consumer, Spring Data JPA + PostgreSQL driver + Flyway, Spring Data Redis, springdoc-openapi).
- **Tests:** Testcontainers (Kafka, PostgreSQL, Redis) in `odds-feed` and `bet-service`. `./scripts/verify.sh` and CI now need Docker for integration tests; the GitHub runner already provides it.
- **Kafka:** new topics `match.events` and `odds.updated` (3 partitions each, created by odds-feed); consumer group `bet-service`.
- **Data:** `bet_db.matches` table, plus Flyway's history table; Redis keys `odds:{matchId}`.
- **APIs:** `GET /matches`, `GET /matches/{id}/odds`, Swagger UI at `/swagger-ui.html` and the spec at `/v3/api-docs` on bet-service (port 8082).
- **Project rule exception:** bet-service's consumers do not use `processed_events` yet (CLAUDE.md invariant 4); see design.md for why redelivery is still safe.
