# Design

## Context

See proposal.md (Why) for motivation. These are the facts from the code that shape this design:

- **settlement-service:** only a skeleton. It has a web and actuator starter, empty hexagonal packages and an `ArchitectureTest` using `allowEmptyShould`. It has no DB, Kafka or common-events dependency yet. `settlement_db` and the `settlement` user already exist (`infra/postgres/init`), and the service runs on port 8084.
- **Inputs to settlement:**
  - `bet.accepted` (`BetAcceptedEvent`, keyed by `matchId`) carries everything settlement needs: user, match, selection, stake and odds, at scale 2.
  - `match.events` `FINISHED` carries `result` in `Selections.ALL`.
  - The two topics are separate, so Kafka gives no ordering *between* them.
- **wallet-service:**
  - `Wallet` is immutable and offers `deposit` and `reserve`; the version is carried and `@Version` lives in `WalletEntity`.
  - The ledger table `transactions` has a named check `transactions_type_check (DEPOSIT, RESERVE)` that "Stage 5 can widen". It also has the check `bet_id_iff_bet_type ((type='DEPOSIT') = (bet_id IS NULL))`, which already fits the new types, and the unique index `transactions_one_reserve_per_bet`.
  - `KafkaConsumerConfig`: a failed record is retried 2 × 1 s, then logged and skipped. `EventSerializationException` and `IllegalArgumentException` are not retried.
- **bet-service:**
  - `Bet` has `accept` and `reject`, which return `this` on a repeat and throw `BetAlreadyDecidedException` on a contradiction.
  - `RecordFundsOutcomeService` is the template for a status change, followed by a notify after commit.
  - `BetStatusNotifier` is implemented by `SseBetStatusBroadcaster`, whose payload is `BetResponse`.
  - Redis access goes through ports, with Lua scripts in `resources/redis`. Redis failures are wrapped in `ServiceUnavailableException`, which maps to 503.
  - `bets.status` has the named check `bets_status_check`.
- **No processed_events (Stage 6):** every consumer must be idempotent by construction, as in Stage 4.

## Goals / Non-Goals

**Goals:**
- Money is exact: the payout is computed in `BigDecimal`, truncated to the cent, and carried as a JSON number end to end. Redis scores are integers (cents).
- Every bet is settled once, in settlement-service, in the wallet and in bet-service, under redelivery, reordering of `bet.accepted` and `FINISHED`, and concurrent processing.
- Each service changes only its own database, and its events leave through its own outbox.

**Non-Goals:**
- Voiding bets of matches that never finish.
- Re-settling after a corrected result.
- Leaderboard periods or resets.
- Exposing settlements over HTTP from settlement-service.
- Cross-service automated tests (decided with the user; see D12).

## Decisions

### D1. Contract first: `BetSettledEvent` in `common-events`

```java
public enum BetOutcome { WON, LOST }

public record BetSettledEvent(UUID eventId, UUID betId, UUID userId, UUID matchId,
        BetOutcome outcome, BigDecimal payout, Instant occurredAt)
```

- **Validation in the constructor:**
  - Every field is non-null.
  - `payout` has at most 2 decimals (never rounded silently) and is normalised to scale 2.
  - `WON` requires `payout > 0`; `LOST` requires `payout == 0`.
  - The checks go in a new `Amounts.requireNonNegativeMoney` plus an outcome check, with messages that name `payout`.
- **Enum instead of String constants** (unlike `Selections`): `outcome` drives `switch` logic in three services, and Jackson already fails on an unknown enum value. This mirrors `MatchEventType`, an enum in `MatchEvent`.
  - `EventJson` turns the Jackson failure into `EventSerializationException`. The spec requires the message to name `outcome`; Jackson's original message omits the field, so `EventJson.rootMessage` prefixes the field path of a `JsonMappingException` (e.g. `outcome: Cannot deserialize …`), and `EventJsonTest` asserts it.
- **Why not add `stake` to the event:** the user's contract does not have it. The wallet's own `RESERVE` entry is the authoritative stake (D6).
- **`Topics.BET_SETTLED = "bet.settled"`**, keyed by `betId`, with Javadoc stating the key.
- **Tests:** `BetSettledEventTest`, plus `EventJsonTest` (a round trip and the documented sample written back byte-identical). `FrameworkFreeClasspathTest` stays green.

### D2. Payout calculation (settlement domain)

```java
static BigDecimal payout(BigDecimal stake, BigDecimal odds) {
    return stake.multiply(odds).setScale(2, RoundingMode.DOWN);
}
```

- **Rounding:** `RoundingMode.DOWN` was chosen with the user. It truncates toward zero, so the house never pays out a fraction of a cent it does not owe.
- **Precision:** `multiply` of two scale-2 values gives an exact scale-4 product, so no `MathContext` is needed and nothing is lost before rounding.
- **Where:** a pure function on the domain record `AcceptedBet`, `Settlement settle(String result, Instant now)`. It returns `WON` with the payout, or `LOST` with `0.00`.
- **Tests:** `PayoutTest` / `AcceptedBetTest` cover every scenario of the spec's "Payout calculation" requirement, plus a parameterised table: products that land exactly on a cent, products with .xx99, scale-0 inputs such as `50` and `2`, and the result always at scale 2.

### D3. settlement-service structure (hexagonal)

```
domain/        AcceptedBet (record + settle), Settlement (record), Outcome (WON, LOST), MatchResult check
application/   port/in:  RecordAcceptedBet, SettleMatch
               port/out: AcceptedBets, Matches, Settlements, SettlementAnnouncements (outbox), Transactions
               RecordAcceptedBetService, SettleMatchService
adapters/inbound/kafka    BetAcceptedListener, MatchEventsListener (ignores non-FINISHED)
adapters/outbound/persistence  JPA entities + Spring Data repos + adapters, SpringTransactions
adapters/outbound/outbox  BetSettledEventMapper, OutboxSettlementAnnouncements, OutboxRelay (copy of wallet's)
config/        ApplicationConfig (Clock, services), KafkaConsumerConfig, KafkaProducerConfig,
               KafkaTopicsConfig (bet.settled, 3 partitions), OutboxProperties, SchedulingConfig
```

- The domain and application layers do not depend on `pl.betstream.events`; listeners and mappers translate. This is the rule wallet-service follows, enforced by `ArchitectureTest`.
- **Why copy the outbox relay** instead of extracting a shared library: this follows Stage 4 D7. A third copy is noted as a refactoring candidate, outside this change.

### D4. `settlement_db` schema: `V1__create_settlement_tables.sql`

```sql
CREATE TABLE matches (            -- per-match lock row; result once FINISHED was consumed
    match_id    uuid        PRIMARY KEY,
    result      varchar(1)  CHECK (result IN ('1','X','2')),
    finished_at timestamptz,
    CONSTRAINT result_iff_finished CHECK ((result IS NULL) = (finished_at IS NULL))
);
CREATE TABLE accepted_bets (      -- projection of bet.accepted
    bet_id      uuid          PRIMARY KEY,
    user_id     uuid          NOT NULL,
    match_id    uuid          NOT NULL,
    selection   varchar(1)    NOT NULL CHECK (selection IN ('1','X','2')),
    stake       numeric(12,2) NOT NULL CHECK (stake > 0),
    odds        numeric(8,2)  NOT NULL CHECK (odds >= 1.01),
    accepted_at timestamptz   NOT NULL
);
CREATE INDEX accepted_bets_match_idx ON accepted_bets (match_id);
CREATE TABLE settlements (
    bet_id     uuid          PRIMARY KEY REFERENCES accepted_bets (bet_id),
    user_id    uuid          NOT NULL,              -- carried so bet.settled needs no join
    match_id   uuid          NOT NULL,
    outcome    varchar(4)    NOT NULL CHECK (outcome IN ('WON','LOST')),
    payout     numeric(20,2) NOT NULL CHECK (payout >= 0),
    settled_at timestamptz   NOT NULL,
    CONSTRAINT payout_matches_outcome CHECK ((outcome = 'WON') = (payout > 0))
);
-- + settlements append-only trigger (UPDATE/DELETE refused), as wallet's ledger
-- + outbox (identical to wallet_db's)
```

- **`matches` is beyond the user's list of tables.** It is needed for two things:
  - to store the result, so that a late `bet.accepted` can settle at once;
  - as a per-match lock row (D5).
- **`payout` is `numeric(20,2)`:** stake `numeric(12,2)` × odds `numeric(8,2)` can exceed 14 digits, so the column is sized for the worst case.

### D5. Settlement flows and the reordering race

The two flows run on different topics, possibly on different consumer threads. A naive implementation loses a bet when `FINISHED` and `bet.accepted` are processed at the same time: the FINISHED transaction sees no bet, and the accepted transaction sees no result. Both flows therefore serialize on the match row:

```
lockMatch(matchId):  INSERT INTO matches (match_id) VALUES (?) ON CONFLICT DO NOTHING;
                     SELECT ... FROM matches WHERE match_id = ? FOR UPDATE;
```

- **`SettleMatchService.finished(matchId, result)`**, in one transaction:
  1. Lock the match.
  2. If no result is stored, store it.
  3. If a different result is already stored, log an error and stop, because re-settlement is a non-goal.
  4. Load the accepted bets of the match that have no settlement (`LEFT JOIN settlements … WHERE s.bet_id IS NULL`).
  5. For each bet, call `settle` → insert into `settlements` → record the `bet.settled` outbox row (key `betId`).
- **`RecordAcceptedBetService.accepted(bet)`**, in one transaction:
  1. Lock the match.
  2. Insert the projection row if it is missing; a duplicate is a no-op.
  3. If the match has a result and the bet has no settlement, settle it as above.
- **Why `FOR UPDATE` and not just the insert:** `INSERT … ON CONFLICT DO NOTHING` only waits while another transaction's insert of the same key is uncommitted. Once the row exists (any earlier event of the match), only the row lock serializes the two flows. The race test pre-creates the row, and it fails when `FOR UPDATE` is removed.
- **Idempotency:** the `settlements` PK plus the "no settlement yet" filter make a redelivered event a no-op. A crash between commit and offset commit therefore re-runs to nothing new.
- **Alternatives rejected:**
  - Postgres advisory locks: invisible in the schema and harder to test.
  - Relying on co-partitioning (both topics have 3 partitions and are keyed by `matchId`): Spring does not guarantee that the same consumer thread gets partition *n* of both topics, so this is fragile.
  - `SERIALIZABLE` isolation: works, but needs retry handling everywhere.
- **Large matches:** all of a match's bets are settled in one transaction. That is fine for demo volumes; Risks notes the limit.

### D6. wallet-service: `bet.settled` consumer

- **Migration `V2__settlement_ledger_types.sql`:**
  - Drop and re-add `transactions_type_check` with `DEPOSIT, RESERVE, PAYOUT, SETTLEMENT_LOSS`.
  - `CREATE UNIQUE INDEX transactions_one_settlement_per_bet ON transactions (bet_id) WHERE type IN ('PAYOUT','SETTLEMENT_LOSS')`. This is the database backstop for "settled once".
- **Domain:**
  - `LedgerEntryType` gains `PAYOUT` and `SETTLEMENT_LOSS`.
  - The `LedgerEntry` invariant becomes `betId present ⇔ type != DEPOSIT`.
  - New factories `payout(id, userId, betId, amount, now)` and `settlementLoss(...)`.
- **New `Wallet` methods:**
  - `settleWin(stake, payout)`: `reserved -= stake`, `available += payout`.
  - `settleLoss(stake)`: `reserved -= stake`.
  - Both throw `IllegalStateException` if `reserved < stake`, which should never happen given the reservation.
- **New `Ledger` methods:** `findReservation(betId) → Optional<LedgerEntry>` and `hasSettlement(betId)`.
- **`SettleFundsService.settle(betId, userId, outcome, payout)`**, in one transaction:
  1. If `hasSettlement(betId)`, it is a repeat: return `ALREADY_SETTLED`.
  2. Otherwise, `findReservation(betId)`. If there is none, throw `NoReservationException`, which is not retried, so the record is logged and skipped.
  3. Check that the reservation's user equals the event's `userId`; a mismatch also throws `NoReservationException`.
  4. Load the wallet, apply `settleWin` or `settleLoss` with the reservation's amount, save, and append `PAYOUT` (payout amount) or `SETTLEMENT_LOSS` (stake amount).
- **Concurrency:** an optimistic-lock failure (`ConcurrentWalletUpdateException`) is retried by the existing error handler (2 × 1 s) against fresh state. That satisfies "Concurrent settlement"; tuning is Stage 6.
- **No outbox event:** nothing downstream needs a wallet "settled" event.
- **Why the stake comes from the ledger and not from the event:** the wallet owns money and trusts only its own records. A buggy or forged event cannot release more than was reserved.
- **Ledger semantics:** a `PAYOUT` entry of the payout amount implicitly also releases the stake. The user asked for one ledger row per settlement. The README's "Design decisions" section records this, so the ledger can still be reconciled: `available + reserved = Σ DEPOSIT + Σ PAYOUT − Σ SETTLEMENT_LOSS − Σ (stakes of WON bets)`.

### D7. bet-service: domain and persistence

- **`BetStatus`** gains `WON` and `LOST`.
- **`Bet` gains `Optional<BigDecimal> payout`.** The invariant is: present ⇔ status ∈ {WON, LOST}, and `WON ⇒ payout > 0`, `LOST ⇒ payout = 0`.
- **`Bet.settle(BetOutcome outcome, BigDecimal payout)`:**
  - From `ACCEPTED`: returns the new bet.
  - The same status with an equal payout: returns `this`, a repeat.
  - Anything else (`PENDING`, `REJECTED`, the opposite outcome or a different payout): throws `BetAlreadyDecidedException`, a contradiction.
  - The domain has its own `BetOutcome` enum; bet-service's domain must not use common-events.
- **`V4__bet_settlement.sql`:**
  - Widen `bets_status_check` to the five statuses.
  - `ADD COLUMN payout numeric(20,2)`.
  - Add the check `bets_payout_iff_settled ((status IN ('WON','LOST')) = (payout IS NOT NULL))`.
  - Add the check `bets_payout_fits_outcome` (`WON ⇒ payout > 0`, `LOST ⇒ payout = 0`), repeating the domain rule.
- **Code changes:** `BetEntity` gets `payout`; `PlacedBets.updateStatus` also writes the payout; `BetResponse` gets `payout` (`@JsonInclude(NON_NULL)`) and the status schema lists five values.

### D8. bet-service: `RecordSettlementService` and the leaderboard

- **`RecordSettlementService.settled(betId, outcome, payout)`** follows the `RecordFundsOutcomeService` template. The leaderboard is credited to the user stored with the bet, so the event's `userId` is not needed:
  1. In one transaction: load the bet (`UnknownBetException` if missing, not retried), call `settle`, then `updateStatus` on an actual change.
  2. After the commit, on a change, notify through `Notifications.send(notifier, bet)`.
  3. Then, for a `WON` bet, whether it changed or was a repeat, call `leaderboard.recordWin(betId, userId, payout)`. A contradiction logs and does nothing.
- **Leaderboard port** `Leaderboard { void recordWin(UUID betId, UUID userId, BigDecimal payout); List<LeaderboardEntry> top(int limit); }`.
- **Redis adapter** `RedisLeaderboard` uses the script `leaderboard-win.lua`:

  ```lua
  -- KEYS[1]=leaderboard:counted  KEYS[2]=leaderboard  ARGV[1]=betId ARGV[2]=cents ARGV[3]=userId
  if redis.call('SADD', KEYS[1], ARGV[1]) == 1 then
    redis.call('ZINCRBY', KEYS[2], ARGV[2], ARGV[3]) return 1 end
  return 0
  ```

  - The script is atomic, so a bet is counted exactly once.
  - Calling it on repeats too heals the case "status committed, Redis failed": the listener throws `ServiceUnavailableException`, Kafka retries, the retry finds the bet already `WON`, and it still calls `recordWin`. This is the spec's "Leaderboard update failed the first time" scenario.
- **Scores are integer cents** (`payout.movePointRight(2).longValueExact()`): Redis scores are IEEE doubles, which hold integers exactly up to 2^53, whereas summing `105.10` as a double drifts. `top` converts back with `BigDecimal.valueOf(score).movePointLeft(2).setScale(2)`.
- **Alternatives rejected:**
  - Scores in units (floats drift).
  - Doing `ZINCRBY` inside the DB transaction: Redis is not transactional with Postgres, so it would double-count on rollback or retry.
  - `ZINCRBY` only on an actual change: it loses the increment if Redis fails after commit.
- **`top(limit)`** is `ZREVRANGE leaderboard 0 limit-1 WITHSCORES`. Equal scores come back in reverse lexicographic order of `userId`, which is deterministic as the spec requires. `rank` is the 1-based index.
- **`LeaderboardController`:**
  - `GET /leaderboard?limit` with `@Min(1) @Max(100)` and a default of 10. A violation gives 400 as problem details, through the existing handler.
  - It returns `[{rank, userId, totalWinnings}]`.
  - `ServiceUnavailableException` → 503. OpenAPI annotations as for other endpoints.
- **Known growth:** `leaderboard:counted` grows by one id per won bet. That is accepted for this project; see Risks.

### D9. Kafka wiring

| Service | Listener | Topic(s) | Group |
|---|---|---|---|
| settlement | `BetAcceptedListener` | `bet.accepted` | `settlement-service` |
| settlement | `MatchEventsListener` | `match.events` (non-`FINISHED` ignored) | `settlement-service` |
| wallet | `BetSettledListener` | `bet.settled` | `wallet-service` |
| bet | `BetSettledListener` | `bet.settled` | `bet-service` |

- **Error handling:** settlement-service copies wallet's `KafkaConsumerConfig` (2 × 1 s, then log and skip; unreadable payloads are not retried).
  - wallet adds `NoReservationException` to the non-retryable exceptions.
  - bet already treats `UnknownBetException` as non-retryable.
- **Topics:** settlement-service creates `bet.settled` (3 partitions). The test `TestcontainersConfiguration` of wallet and bet creates the `bet.settled` topic, since auto-create is disabled.
- **Offsets:** `auto-offset-reset: earliest` for settlement, so a fresh start builds the projection from retained `bet.accepted` events.

### D10. settlement-service build and configuration

- **`pom.xml`** gains `common-events`, `spring-boot-starter-data-jpa`, `postgresql`, `flyway-core`, `flyway-database-postgresql`, `spring-kafka`, and for tests `spring-boot-testcontainers`, testcontainers `postgresql`, `kafka`, `junit-jupiter` and `awaitility`. Versions come from the parent, as in wallet-service. There is no Redis or springdoc dependency: the service has no API besides health.
- **`application.yml`:**
  - datasource `jdbc:postgresql://localhost:5432/settlement_db` with user `settlement`;
  - `ddl-auto: validate`;
  - Kafka group `settlement-service` with `earliest` and String deserializers, `concurrency: 3`;
  - `betstream.outbox.*` with the same defaults as wallet-service.
- **Tests:** `ApplicationContextTest` is replaced by `ApplicationContextIT` (containers; health UP; `bet.settled` with 3 partitions). `ArchitectureTest` loses `allowEmptyShould` and gains the "application must not depend on adapters / on common-events" rules.

### D11. SSE

No code change in the broadcaster: `BetResponse` gains `payout`, and `RecordSettlementService` notifies only on an actual change. The `bet-status-stream` spec already covers "changes status"; the new behaviour is specified in `bet-outcome`.

### D12. Tests

Following the user's decision, each service has its own integration test against real containers, with the test playing the neighbouring services on Kafka. Every scenario in the new and modified specs maps to one of these tests:

- **common-events:**
  - `BetSettledEventTest`: every event-contracts scenario.
  - `EventJsonTest`: the round trip and the sample.
- **settlement-service:**
  - Unit tests:
    - `AcceptedBetTest` / `PayoutTest`: payout and outcome.
    - `RecordAcceptedBetServiceTest` and `SettleMatchServiceTest`, with in-memory fakes: winners and losers, a match without bets, a duplicate FINISHED, a late accepted bet, a conflicting result, and outbox failure rolling back.
  - `SettlementPersistenceIT`:
    - V1 applied; the DB rejects a `WON` with payout 0, a second settlement of a bet, and `UPDATE` on settlements.
    - The race: two threads run `finished` and `accepted` concurrently 50 times, and each bet is settled exactly once.
  - `SettlementFlowIT`: Kafka in → `bet.settled` out (keyed by `betId`, payload checked); duplicates; late acceptance; `CREATED`/`STARTED` ignored; `not-json` skipped.
- **wallet-service:**
  - `WalletTest`: `settleWin`/`settleLoss`.
  - `LedgerEntryTest`: the new factories and the invariant.
  - `SettleFundsServiceTest`: won, lost, repeat, no reservation, user mismatch, the other reservation untouched.
  - `WalletPersistenceIT`: V2 and the unique index.
  - `FundsSettlementIT`: deposit → `bet.placed` → reserved, then `bet.settled` → balances and ledger; duplicate; unknown bet skipped while the next is processed; settlement racing a deposit.
- **bet-service:**
  - `BetTest`: the settle transitions.
  - `RecordSettlementServiceTest`: the leaderboard is called on change and on repeat, not on contradiction or loss.
  - `RedisLeaderboardIT`: once per bet, cents exactness 105.00 + 0.10, ordering and ties, limit.
  - `LeaderboardControllerTest`: 200, 400, 503, empty.
  - `BetPersistenceIT`: V4.
  - `BetSettlementIT`: accepted bet + `bet.settled` on Kafka → REST status and payout, SSE event, leaderboard; duplicate; Redis briefly paused → retry counts the win once.

### D13. Configuration additions

- **settlement-service:** see D10.
- **bet-service:** new key `betstream.leaderboard.key` (default `leaderboard`; counted bet ids in `<key>:counted`) in a new `LeaderboardProperties`. The limit range 1–100 is part of the API contract, so it is fixed in the controller rather than configurable.
- **wallet-service:** no new settings.

## Risks / Trade-offs

- **[No `processed_events`, deviating from invariant 4]** → Every consumer is naturally idempotent (D5, D6, D8). The DB backstops are `settlements` PK, the unique settlement index in the ledger and the status-transition rules. Stage 6 adds `processed_events`.
- **[A result corrected after FINISHED is ignored]** → It is logged as an error and settled bets stay final. Re-settlement is a non-goal.
- **[A match with very many bets settles in one transaction]** → Acceptable at demo volume. Later, chunk the settlement by bet with the match lock held, or settle per bet via outbox fan-out.
- **[`bet.settled` with no reservation in the wallet is skipped]** → It should be impossible, since settlement sees only accepted bets, which were reserved. It is logged loudly; Stage 6's DLT will capture it.
- **[`leaderboard:counted` grows forever]** → About 40 bytes per won bet; acceptable here. An alternative is a per-season key with a TTL once periods exist.
- **[Redis down during `bet.settled`]** → The bet status still commits. The listener's retries (2 × 1 s) usually cover a short blip. A longer outage skips the record, and the win is never counted; that leaderboard drift is accepted until Stage 6's DLT allows a replay. The leaderboard is derived data, not money.
- **[Third copy of the outbox relay]** → This is deliberate duplication, as in Stage 4. Extracting a shared module is a later refactoring.
- **[Wallet `numeric(14,2)` could overflow on absurd payouts]** → Stake and odds limits make this unreachable in practice. The DB rejects the write rather than truncating, and the record is skipped and logged.

## Migration Plan

- **Additive migrations:**
  - `settlement_db` V1 is new.
  - `wallet_db` V2 widens a check and adds a partial unique index.
  - `bet_db` V4 widens a check and adds a nullable column with an iff-check that existing rows satisfy (none are WON or LOST).
- **Deploy order:** common-events, then settlement-service (which creates `bet.settled`), then wallet-service and bet-service. Because the topics are pre-created, consumers starting first just wait.
- **Existing accepted bets** from before the deploy reach settlement through `earliest` replay of `bet.accepted`, if it is still retained.
- **Rollback:** stop settlement-service. Bets stay `ACCEPTED` and stakes stay reserved, so no money moves. The migrations can stay in place.
