# Proposal

## Why

Implements **Stage 5** of `docs/ARCHITECTURE.md` (section 9: "settlement-service i wypłaty"; flow 4C, steps 3–6). After Stage 4 an accepted bet keeps its stake in `reserved` forever. When a match finishes, nothing settles its bets, no winnings are paid out, and bets never leave `ACCEPTED`. Stage 5 closes the bet lifecycle. settlement-service settles every accepted bet of a finished match and announces the outcome on `bet.settled`. wallet-service then pays winners and releases or consumes the reserved stake. bet-service marks the bet `WON` or `LOST` and keeps a Redis leaderboard of winners. No service touches another service's database.

## What Changes

- **common-events (contract first):** new immutable record `BetSettledEvent` (`eventId`, `betId`, `userId`, `matchId`, `outcome` `WON`/`LOST`, `payout`, `occurredAt`), with validation and serialization tests. A `WON` event has a payout greater than 0; a `LOST` event has a payout of exactly 0.00. A new topic constant `bet.settled` is keyed by `betId`.
- **settlement-service (hexagonal; business logic added to the existing skeleton):**
  - Flyway migrations in `settlement_db`:
    - `accepted_bets`: the projection built from `bet.accepted`.
    - `matches`: the per-match lock row, plus the result once the match is finished.
    - `settlements`: `bet_id` PK, `match_id`, `outcome`, `payout`, `settled_at`.
    - `outbox`.
  - Kafka consumer of `bet.accepted`: stores the bet in the projection. A bet accepted after its match already finished is settled at once.
  - Kafka consumer of `match.events` (`FINISHED` with `result`): settles every accepted, not yet settled bet of that match. A bet is `WON` with `payout = stake × odds`, truncated to the cent, or `LOST` with `payout = 0`. For each bet, one transaction stores the settlement row and a `bet.settled` outbox record keyed by `betId`.
  - An outbox relay publishes the records, like the relays in bet-service and wallet-service.
- **wallet-service:** Kafka consumer of `bet.settled`. The stake is read from the bet's own `RESERVE` ledger entry.
  - `WON`: `reserved -= stake`, `available += payout`, one `PAYOUT` ledger entry.
  - `LOST`: `reserved -= stake`, one `SETTLEMENT_LOSS` ledger entry.
  - A bet is settled in the wallet at most once.
- **bet-service:**
  - Statuses `WON` and `LOST`. A bet can move to them only from `ACCEPTED`. A settled bet carries its `payout`.
  - Kafka consumer of `bet.settled` that updates the status, then pushes the change on `GET /bets/stream`.
  - A Redis sorted-set leaderboard: on `WON` the payout is added to the user's score, exactly once per bet.
  - `GET /leaderboard` returns the top winners from Redis.
  - Bet responses show the new statuses and `payout`.
- **Tests:**
  - Unit tests of the payout calculation (`BigDecimal` scale and rounding).
  - Per-service Testcontainers ITs, where each test plays the neighbouring services on Kafka:
    - settlement: `bet.accepted` + `match.events FINISHED` in, then `bet.settled` out.
    - wallet: `bet.settled` in, then balances and ledger checked.
    - bet: `bet.settled` in, then status via REST and SSE, and the leaderboard.
  - The final task adds a manual full-stack check across all services on the Compose stack. There is no single multi-service automated test (decided with the user).

**Out of scope:**
- `processed_events` deduplication and DLT
- tuning of `@Version` retries
- Kafka-restart chaos tests
- OpenTelemetry and Grafana
- voiding or cancelling bets of matches that never finish
- leaderboard reset or periods
- cross-service end-to-end automated tests

**Deliberate deviation from `openspec/CLAUDE.md` invariant 4** (`processed_events` on every consumer), as in Stage 4: the new consumers are safe against redelivery through natural idempotency instead:
- settlement: `settlements` PK `bet_id`; the projection keyed by `bet_id`.
- wallet: a unique index on one settlement entry per bet.
- bet: status transitions only from `ACCEPTED`.
- leaderboard: a Redis set of counted bet ids, updated atomically with the score.

## Capabilities

### New Capabilities
- `bet-settlement`: settlement-service. It builds the accepted-bet projection, settles bets when their match finishes, computes payouts, and emits `bet.settled` through its outbox.
- `funds-settlement`: wallet-service's handling of `bet.settled`. It pays out winnings, consumes lost stakes, and records the ledger entries.
- `bet-outcome`: bet-service's handling of `bet.settled`. It applies `ACCEPTED → WON / LOST` and announces the change to live clients.
- `leaderboard`: the Redis ranking of winners and `GET /leaderboard`.

### Modified Capabilities
- `event-contracts`: adds the `BetSettledEvent` contract and the `bet.settled` topic and key.
- `outbox-relay`: settlement-service runs the same relay, and topic creation covers `bet.settled`.
- `bet-history`: bets can be `WON` or `LOST`, and settled bets show their `payout`.
- `wallet`: the ledger gains the `PAYOUT` and `SETTLEMENT_LOSS` entry types, each with its bet id.

## Impact

- **Code:**
  - `common-events`: `BetSettledEvent`, `BetOutcome`, `Topics.BET_SETTLED`.
  - `settlement-service`:
    - domain: `AcceptedBet`, `Settlement`, payout calculation.
    - application: use cases and ports.
    - adapters: JPA, Kafka listeners, outbox relay.
    - config.
  - `wallet-service`: `Wallet.settleWin` / `settleLoss`, new ledger factories, `SettleFundsService`, `BetSettledListener`.
  - `bet-service`:
    - `Bet.settle`, `RecordSettlementService`, `BetSettledListener`.
    - leaderboard port with a Redis adapter and a Lua script.
    - `LeaderboardController`.
- **Database:**
  - `settlement_db`: `V1` adds `accepted_bets`, `matches`, `settlements` and `outbox`.
  - `wallet_db`: `V2` widens the ledger type check and adds a unique index of one settlement entry per bet.
  - `bet_db`: `V4` widens the status check and adds `payout`.
- **Kafka:**
  - new topic `bet.settled`, with 3 partitions, created by settlement-service.
  - new consumer group `settlement-service` on `bet.accepted` and `match.events`.
  - the `wallet-service` and `bet-service` groups subscribe to `bet.settled`.
- **Redis:** new keys `leaderboard` (ZSET, score in cents) and `leaderboard:counted` (SET of bet ids).
- **API:**
  - `GET /leaderboard?limit=` (bet-service).
  - Bet responses gain `WON` / `LOST` and `payout`.
- **Dependencies:** settlement-service gains common-events, data-jpa, PostgreSQL, Flyway, spring-kafka and the Testcontainers test stack, at the same versions as wallet-service. It needs no Redis and no Compose changes.
