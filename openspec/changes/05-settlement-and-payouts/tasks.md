# Tasks

## 1. Event contract in `common-events` (contract first)

- [x] 1.1 Add `BetOutcome` (`WON`, `LOST`), `Amounts.requireNonNegativeMoney`, `BetSettledEvent` (the payout/outcome rule) and `Topics.BET_SETTLED` (keyed by `betId`, with Javadoc), as in design D1. Verify that `BetSettledEventTest` covers every scenario of the event-contracts "Bet settled event" requirement, that `BetAcceptedEventTest` still passes, and that `./mvnw -pl common-events verify` passes.
- [x] 1.2 Extend `EventJsonTest` with a `BetSettledEvent` round trip (`WON` and `LOST`), the documented sample being parsed and written back byte-identical, and the `outcome` `VOID` / missing errors naming `outcome`. Verify that `./mvnw -pl common-events verify` passes, including `FrameworkFreeClasspathTest`.

## 2. settlement-service: domain

- [x] 2.1 Add `Outcome`, `Settlement` and `AcceptedBet` with `settle(result, now)` and the truncating payout (design D2). Verify that `AcceptedBetTest` covers every scenario of the bet-settlement "Payout calculation" requirement plus the parameterised rounding table (always scale 2, never rounded up), and that a non-`1/X/2` result is rejected.

## 3. settlement-service: build and persistence

- [x] 3.1 Add the dependencies of design D10 to `settlement-service/pom.xml` and the datasource, JPA, Kafka and outbox settings to `application.yml`. Add a test `TestcontainersConfiguration` (Postgres `settlement_db`/`settlement`, Kafka without auto-create, topics `bet.accepted` and `match.events`). Replace `ApplicationContextTest` with `ApplicationContextIT` (health UP). Verify that `./mvnw -pl settlement-service -am verify` passes.
- [x] 3.2 Add `db/migration/V1__create_settlement_tables.sql` exactly as in design D4 (with the settlements append-only trigger and the outbox). Verify that `SettlementPersistenceIT` shows V1 applied, and that the DB rejects a `WON` with payout 0, a `LOST` with payout > 0, a second settlement of one bet, and `UPDATE`/`DELETE` on `settlements`.
- [x] 3.3 Add the application ports (`AcceptedBets`, `Matches` with `lock`/`recordResult`, `Settlements` with `findUnsettled(matchId)`/`add`, `SettlementAnnouncements`, `Transactions`) with in-memory fakes. Add their JPA adapters (`matches` lock via `INSERT … ON CONFLICT DO NOTHING` + `SELECT … FOR UPDATE`) and `SpringTransactions`. Verify that `SettlementPersistenceIT` covers projection insert-if-missing twice → one row, `findUnsettled` excluding settled bets, and the lock blocking a second transaction on the same match.

## 4. settlement-service: settlement flows

- [x] 4.1 Add `SettleMatchService` and `RecordAcceptedBetService` (design D5) and wire them in `ApplicationConfig` with a `Clock`. Verify that `SettleMatchServiceTest` and `RecordAcceptedBetServiceTest` cover winners and losers, a match without bets, a duplicate FINISHED, a duplicate bet.accepted, a late bet.accepted settled at once, a conflicting second result logged and ignored, and settlement + announcement in one transaction.
- [x] 4.2 Add outbox persistence, `BetSettledEventMapper` and `OutboxSettlementAnnouncements`. Verify that `SettlementPersistenceIT` shows a settlement writing one `PENDING` outbox row keyed by `betId` whose payload parses as `BetSettledEvent`, and that a forced outbox failure rolls back all settlements of the match.
- [x] 4.3 Add the race test to `SettlementPersistenceIT`: 50 rounds of `finished(M)` and `accepted(B on M)` running concurrently on two threads. Verify that each bet ends with exactly one settlement and one outbox row (bet-settlement "Concurrent finish and acceptance").
- [x] 4.4 Add `KafkaProducerConfig`, `KafkaTopicsConfig` (`bet.settled`, 3 partitions), `OutboxProperties`, `SchedulingConfig` and `OutboxRelay` (a copy of wallet-service's). Verify `OutboxRelayTest` (ordered send, mark sent, stop on first failure) and that `ApplicationContextIT` asserts `bet.settled` with 3 partitions.
- [x] 4.5 Add `KafkaConsumerConfig` (copied from wallet: 2 × 1 s retries, unreadable payloads not retried), `BetAcceptedListener` and `MatchEventsListener` (ignoring non-`FINISHED` events). Verify that listener unit tests map events to the use cases, that `CREATED`/`STARTED` events call nothing, and that a malformed payload throws a non-retryable exception.
- [x] 4.6 Add `SettlementFlowIT`, where the test plays bet-service and odds-feed on Kafka:
  - winners and losers → `bet.settled` keyed by `betId` with the correct payout;
  - a match without bets;
  - duplicate FINISHED and duplicate bet.accepted;
  - bet.accepted after FINISHED;
  - `not-json` skipped.

  Verify that every scenario of `specs/bet-settlement` passes. Extend `ArchitectureTest`: remove `allowEmptyShould`; application must not depend on adapters; domain and application must not depend on `pl.betstream.events`. Verify that `./mvnw -pl settlement-service -am verify` passes.

## 5. wallet-service: settling funds

- [x] 5.1 Extend the domain (design D6):
  - `LedgerEntryType` with `PAYOUT` and `SETTLEMENT_LOSS`;
  - the `LedgerEntry` invariant `betId ⇔ type != DEPOSIT`, and the factories `payout` and `settlementLoss`;
  - `Wallet.settleWin(stake, payout)` and `Wallet.settleLoss(stake)`.

  Verify that `WalletTest` covers win, loss, the other reservation staying reserved, and `reserved < stake` throwing; and that `LedgerEntryTest` covers the new factories and the invariant.
- [x] 5.2 Add `db/migration/V2__settlement_ledger_types.sql` (widen `transactions_type_check`; add the unique index `transactions_one_settlement_per_bet`) and `Ledger.findReservation` / `hasSettlement` in `JpaLedger` and `InMemoryLedger`. Verify that `WalletPersistenceIT` shows V2 applied, that the DB rejects a second `PAYOUT`/`SETTLEMENT_LOSS` for one bet and a `PAYOUT` without a bet id, and that both new queries work.
- [x] 5.3 Add `NoReservationException`, the `SettleFunds` port and `SettleFundsService` (design D6), and wire it. Verify that `SettleFundsServiceTest` covers won, lost, repeat → no change, no reservation, a user mismatch, the stake taken from the `RESERVE` entry rather than the event, and an optimistic-lock conflict surfacing as `ConcurrentWalletUpdateException`.
- [x] 5.4 Add `BetSettledListener` and make `NoReservationException` non-retryable in `KafkaConsumerConfig`. Add the topic `bet.settled` to the test `TestcontainersConfiguration`. Verify that `BetSettledListenerTest` maps both outcomes and that a malformed payload is not retried.
- [x] 5.5 Add `FundsSettlementIT`, where the test plays bet-service and settlement-service on Kafka:
  - deposit 100, then `bet.placed` 30 → reserved;
  - `bet.settled` `WON` 63.00 → 133.00/0.00 plus a `PAYOUT` entry;
  - a second bet `LOST` → a `SETTLEMENT_LOSS` entry;
  - a duplicate `bet.settled`;
  - an unknown bet skipped while the next event is still processed;
  - settlement racing a deposit.

  Verify that every scenario of `specs/funds-settlement` and the wallet ledger delta passes, and that `./mvnw -pl wallet-service -am verify` passes.

## 6. bet-service: settled bets

- [ ] 6.1 Add `WON`/`LOST` to `BetStatus`, the domain `BetOutcome`, `Bet.payout` with its invariant, and `Bet.settle(outcome, payout)` (design D7). Verify that `BetTest` covers both transitions from `ACCEPTED`, a repeat returning the same instance, settling a `PENDING`/`REJECTED` bet or with a contradicting outcome or payout throwing, and the payout invariant in `restore`.
- [ ] 6.2 Add `db/migration/V4__bet_settlement.sql`, `payout` in `BetEntity`, and payout in `PlacedBets.updateStatus`. Verify that `BetPersistenceIT` shows V4 applied, the status and payout checks, and that a WON update stores the payout.
- [ ] 6.3 Add `payout` to `BetResponse` (omitted when null; status schema with five values). Verify that `BetQueryControllersTest` covers won and lost bets in `GET /bets/{id}` and the mixed list in `GET /users/{id}/bets`, as in the bet-history delta.

## 7. bet-service: leaderboard

- [ ] 7.1 Add the `Leaderboard` port with `LeaderboardEntry`, `RedisLeaderboard` and `redis/leaderboard-win.lua` (integer-cent scores; Redis errors become `ServiceUnavailableException`), plus the `betstream.leaderboard.*` properties (design D8, D13). Verify that `RedisLeaderboardIT` covers a bet counted once, 105.00 + 0.10 = exactly 105.10, ordering, deterministic ties, the limit, and an empty board; and that a unit test shows the error wrapping.
- [ ] 7.2 Add `LeaderboardController` `GET /leaderboard?limit` with validation and OpenAPI annotations. Verify that the `@WebMvcTest` `LeaderboardControllerTest` covers 200 with rank/userId/totalWinnings at scale 2, the default limit 10, 400 for 0 and 101, 503, and `[]`; and that `ApplicationContextIT` shows `/v3/api-docs` listing the endpoint with `limit`.

## 8. bet-service: consuming `bet.settled`

- [ ] 8.1 Add the `RecordSettlement` port and `RecordSettlementService` (design D8: status in a transaction, then notify on change, then `recordWin` for WON on change *and* repeat), and wire it. Verify that `RecordSettlementServiceTest` covers every scenario of `specs/bet-outcome` at the application level and the leaderboard call matrix: change, repeat, contradiction, loss.
- [ ] 8.2 Add `BetSettledListener` and the topic `bet.settled` to the test `TestcontainersConfiguration`. Verify that `BetSettledListenerTest` maps both outcomes and that an unknown bet or a malformed payload is not retried.
- [ ] 8.3 Add `BetSettlementIT`, where the test plays the upstream services on Kafka: a bet driven to `ACCEPTED`, then `bet.settled` `WON` → `GET /bets/{id}` returns `WON` with its payout, a `java.net.http` SSE client on `/bets/stream?userId=U` receives the `WON` event, and `GET /leaderboard` lists U. Also cover:
  - `LOST` → the leaderboard is unchanged;
  - a duplicate → no SSE event and the score is unchanged;
  - `bet.settled` for a `REJECTED` bet ignored;
  - Redis paused during the first delivery → after a retry the win is counted once.

  Verify that every scenario of `specs/bet-outcome` and `specs/leaderboard` passes and that `./mvnw -pl bet-service -am verify` passes.

## 9. Full-system check and documentation

- [ ] 9.1 Update `README.md`:
  - running settlement-service;
  - following a bet from `ACCEPTED` to `WON`/`LOST` via `GET /bets/{id}` and `curl -N /bets/stream`;
  - `GET /leaderboard`;
  - inspecting `accepted_bets`/`settlements`/`outbox` in `settlement_db`, the new ledger types in `wallet_db`, and `bet.settled` in Kafka UI;
  - "Design decisions" entries for truncating payouts, the per-match lock against the reorder race, the stake taken from the wallet's own ledger, the meaning of a `PAYOUT` entry, the cents-based idempotent leaderboard, and the still-deferred `processed_events`.

  Verify that every new command runs as written.
- [ ] 9.2 Run odds-feed, bet-service, wallet-service and settlement-service against the Compose stack:
  1. Deposit 100 for U and place two bets of 30 on different selections of one match → both `ACCEPTED`, wallet 40/60.
  2. Wait for odds-feed to finish the match, or publish a `FINISHED` event by hand.
  3. Check that one bet is `WON` with payout `30 × odds` truncated, and the other is `LOST`.
  4. Check that the wallet shows `available = 40 + payout` and `reserved = 0`, with a `PAYOUT` and a `SETTLEMENT_LOSS` row in `transactions`.
  5. Check that `GET /leaderboard` lists U with that payout and that `curl -N /bets/stream` showed both transitions.
- [ ] 9.3 Verify the whole build: `./scripts/verify.sh` exits 0, with the unit and integration tests of all modules passing.

## Workflow follow-up

- Push to `master` and confirm that the CI run is green.
- Archive the change after review. Archiving creates `bet-settlement`, `funds-settlement`, `bet-outcome` and `leaderboard`, and syncs the `event-contracts`, `outbox-relay`, `bet-history` and `wallet` deltas into the main specs.
- Stage 6 picks up `processed_events`, the DLT (including skipped `bet.settled` records and the leaderboard drift on a long Redis outage) and optimistic-lock retry tuning.
