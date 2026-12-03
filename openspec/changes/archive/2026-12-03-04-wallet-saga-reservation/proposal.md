# Proposal

## Why

Implements **Stage 4** of `docs/ARCHITECTURE.md` (section 9: "wallet-service i saga rezerwacji środków"; flow 4B steps 7–9 and flow 4D). After Stage 3 a bet is stored as `PENDING` and `bet.placed` reaches Kafka, but nobody owns money yet: no wallet, no deposits, no check that the user can afford the stake, and every bet stays `PENDING` forever. Stage 4 adds wallet-service as the owner of money and closes the choreography saga between bet-service and wallet-service, so a bet ends `ACCEPTED` (stake reserved) or `REJECTED` (not enough funds) without either service touching the other's database. It also produces `bet.accepted`, which Stage 5 (settlement-service) needs for its projection.

## What Changes

- **common-events (contract first):** new immutable records `WalletFundsReservedEvent`, `WalletFundsRejectedEvent` (with a `reason`: `INSUFFICIENT_FUNDS` or `WALLET_NOT_FOUND`) and `BetAcceptedEvent`, with validation and JSON serialization tests; topic constants `wallet.funds-reserved` and `wallet.funds-rejected` (keyed by `betId`) and `bet.accepted` (keyed by `matchId`).
- **wallet-service (hexagonal, new business logic in an existing skeleton module):**
  - Flyway migrations in `wallet_db`: `wallets` (`user_id` PK, `available`, `reserved`, `version`, `CHECK (available >= 0)`, `CHECK (reserved >= 0)`), `transactions` as an append-only ledger (`DEPOSIT`, `RESERVE`), `outbox`.
  - `POST /wallets/{userId}/deposits` with a required `Idempotency-Key` (Redis): credits `available`, writes a `DEPOSIT` ledger row; the first deposit creates the wallet.
  - `GET /wallets/{userId}`: `available` and `reserved`.
  - Kafka consumer of `bet.placed`: in one DB transaction either moves the stake from `available` to `reserved`, writes a `RESERVE` ledger row and an outbox `wallet.funds-reserved` record, or writes an outbox `wallet.funds-rejected` record (insufficient funds or no wallet). A stake is never reserved twice for the same bet.
  - Outbox relay (`@Scheduled` poller) publishing wallet-service's outbox, like bet-service's.
  - OpenAPI for both endpoints.
- **bet-service:**
  - Bet statuses `ACCEPTED` and `REJECTED` (with the rejection reason) in the domain and in `bet_db`.
  - Kafka consumers of `wallet.funds-reserved` / `wallet.funds-rejected`: `PENDING → ACCEPTED` / `PENDING → REJECTED`; a repeated outcome is a no-op.
  - On `ACCEPTED`, a `bet.accepted` outbox record (key `matchId`) in the same transaction as the status change; the existing relay publishes it.
  - `GET /bets/stream` (Server-Sent Events): live status changes of bets, optionally filtered by user.
  - `GET /bets/{id}` and `GET /users/{id}/bets` show the new statuses and the rejection reason.
- **Tests:** unit tests for wallet balance transitions and ledger entries; per-service Testcontainers ITs for both saga paths — wallet-service: `bet.placed` in → `wallet.funds-reserved` / `wallet.funds-rejected` out with balances and ledger checked; bet-service: placed bet + wallet outcome on Kafka → `ACCEPTED` (with `bet.accepted` published) / `REJECTED`, observed through REST and SSE.

**Out of scope:** settlement-service, payouts and releasing reservations, Redis leaderboard, `processed_events` deduplication, DLT, tuning of optimistic-locking retries, a single test that runs both services together (each side of the saga is tested against real Kafka in its own service), cross-instance SSE fan-out.

**Deliberate deviation from `openspec/CLAUDE.md` invariant 4** ("all Kafka consumers MUST use `processed_events`"): `processed_events` is Stage 6 and explicitly out of scope here. The new consumers are made safe against redelivery by natural idempotency instead (a unique ledger entry per bet reservation; bet status transitions only from `PENDING`). The remaining gap is recorded in design.md (Risks).

## Capabilities

### New Capabilities
- `wallet`: wallets in wallet-service — deposits with HTTP idempotency, reading balances, the append-only ledger and the rule that balances never go negative.
- `funds-reservation`: wallet-service's side of the bet saga — consuming `bet.placed`, reserving the stake or rejecting the bet, and emitting the outcome through its outbox.
- `bet-acceptance`: bet-service's side of the saga — applying wallet outcomes to bets (`PENDING → ACCEPTED / REJECTED`) and emitting `bet.accepted`.
- `bet-status-stream`: `GET /bets/stream`, live bet status changes over Server-Sent Events.

### Modified Capabilities
- `event-contracts`: adds the `WalletFundsReservedEvent`, `WalletFundsRejectedEvent` and `BetAcceptedEvent` contracts; "Topics and message keys" and "JSON wire format" are extended to the three new topics and payloads.
- `outbox-relay`: no longer bet-service only — wallet-service runs the same relay for its outbox, and the topic-creation requirement covers `bet.accepted`, `wallet.funds-reserved` and `wallet.funds-rejected`.
- `bet-history`: bets can now be `ACCEPTED` or `REJECTED`, and a rejected bet shows its rejection reason.

## Impact

- **Code:** `common-events` (3 events, `Topics`, `RejectionReasons`); `wallet-service` (domain `Wallet`, `LedgerEntry`; application deposit / balance / reserve use cases and ports; adapters: web, Redis idempotency, JPA, Kafka listener, outbox relay; config); `bet-service` (domain transitions on `Bet`, new use case for wallet outcomes, Kafka listeners, `bet.accepted` mapper, SSE controller and broadcaster, persistence updates).
- **Database:** `wallet_db` gains `wallets`, `transactions`, `outbox` (`V1`); `bet_db` migration `V3` widens the bet status check and adds `rejection_reason`.
- **Kafka:** new topics `wallet.funds-reserved`, `wallet.funds-rejected` (created by wallet-service) and `bet.accepted` (created by bet-service), 3 partitions each; new consumer group `wallet-service`.
- **Redis:** new key family `idem:wallet:{key}` for deposits.
- **API:** `POST /wallets/{userId}/deposits`, `GET /wallets/{userId}` (wallet-service, port 8083); `GET /bets/stream` (bet-service); bet responses gain `ACCEPTED`/`REJECTED` and `rejectionReason`.
- **Dependencies:** wallet-service gains common-events, data-jpa, PostgreSQL, Flyway, data-redis, spring-kafka, validation, springdoc and the Testcontainers test stack (same versions as bet-service). No new infrastructure; no Compose changes.
