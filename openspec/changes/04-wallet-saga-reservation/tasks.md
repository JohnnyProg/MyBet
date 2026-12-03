# Tasks

## 1. Event contracts in `common-events` (contract first)

- [x] 1.1 Add `RejectionReasons` (`INSUFFICIENT_FUNDS`, `WALLET_NOT_FOUND`, `ALL`), the package-private `Amounts` helper (move `BetPlacedEvent`'s stake check into it, messages unchanged), `WalletFundsReservedEvent`, `WalletFundsRejectedEvent` and the `Topics` constants `WALLET_FUNDS_RESERVED`, `WALLET_FUNDS_REJECTED` with key Javadoc (design D1); verify `WalletFundsReservedEventTest` and `WalletFundsRejectedEventTest` cover the event-contracts "Funds reserved event" / "Funds rejected event" scenarios, `BetPlacedEventTest` still passes, and `./mvnw -pl common-events verify` passes
- [x] 1.2 Add `BetAcceptedEvent` and `Topics.BET_ACCEPTED` (keyed by `matchId`); verify `BetAcceptedEventTest` covers "Bet accepted event" and `./mvnw -pl common-events verify` passes
- [x] 1.3 Extend `EventJsonTest` with round trips of the three new events and the three documented JSON samples parsing and being written byte-identical; verify `./mvnw -pl common-events verify` passes, including `FrameworkFreeClasspathTest`

## 2. wallet-service: domain

- [ ] 2.1 Add `Money` (amount > 0, ≤ 2 decimals, scale 2; deposit cap 1 000 000.00), `Wallet` (`open`, `deposit`, `reserve`, version carried) and `InsufficientFundsException`, `WalletNotFoundException` (design D3); verify `WalletTest` covers open → 0/0, deposit, reserve of a part and of exactly `available`, insufficient funds leaving the wallet unchanged, and each invalid amount
- [ ] 2.2 Add `LedgerEntryType` and `LedgerEntry` (`deposit` without bet id, `reservation` with bet id); verify `LedgerEntryTest` covers both factories and amount rules, and `ArchitectureTest` passes with `allowEmptyShould` removed from the domain rules

## 3. wallet-service: build and persistence

- [ ] 3.1 Add the dependencies of design D8 to `wallet-service/pom.xml`, the `wallet_db` datasource, JPA (`ddl-auto=validate`), Redis and Kafka settings to `application.yml` (design D13), and a `TestcontainersConfiguration` (Postgres `wallet_db`/`wallet`, Redis, Kafka without auto-create, topic `bet.placed`); replace `ApplicationContextTest` with `ApplicationContextIT` (health UP against containers); verify `./mvnw -pl wallet-service -am verify` passes
- [ ] 3.2 Add `db/migration/V1__create_wallets_ledger_outbox.sql` exactly as design D4; verify `WalletPersistenceIT` shows V1 applied and that the database rejects negative `available`/`reserved`, a `DEPOSIT` with a bet id, a second `RESERVE` for one bet, and `UPDATE`/`DELETE` on `transactions`
- [ ] 3.3 Add application ports (`Wallets` with `find`/`openIfMissing`/`save`, `Ledger` with `append`/`hasReservation`/`findById`, `FundsOutcomes`, `IdempotencyStore`, `Transactions`) with in-memory test fakes, and the JPA adapters `WalletEntity` (`@Version`), `LedgerEntryEntity`, `JpaWallets`, `JpaLedger`, `SpringTransactions`; verify `WalletPersistenceIT` covers `openIfMissing` twice → one row, save + append inside one transaction, a stale version → optimistic-lock failure, and a ledger primary-key duplicate reported distinctly

## 4. wallet-service: deposits and balance API

- [ ] 4.1 Add `WalletProperties`, `RedisIdempotencyStore` with `idem-release.lua` (prefix `idem:wallet:`, design D5) wrapping Redis errors in `ServiceUnavailableException`; verify `RedisIdempotencyStoreIT` covers claim/complete/replay, mismatch, in-progress, release-only-own and TTLs, and a unit test shows the wrapping
- [ ] 4.2 Add `DepositService` and `GetWalletService` (flow of design D5, deterministic `depositId`, release on any failure after claim, ledger-PK backstop, `ConcurrentWalletUpdateException`) and wire them in `ApplicationConfig` with a `Clock` bean; verify `DepositServiceTest` and `GetWalletServiceTest` cover every wallet application row of design D12
- [ ] 4.3 Add `WalletController`, request/response DTOs, `ApiExceptionHandler` mappings and OpenAPI annotations (design D8); verify `@WebMvcTest` `WalletControllerTest` covers 201 + `Location`, each 400 case of wallet "Deposit validation", 404, both 409 reasons, 422, 503 and GET 200 with scale-2 amounts
- [ ] 4.4 Extend `ApplicationContextIT` with a deposit flow against real containers: deposit, replay with the same key, `GET /wallets/{userId}`, the spec's "Lost update prevented" scenario with retries on 409, and `/v3/api-docs` listing both endpoints with their headers and responses; verify `./mvnw -pl wallet-service -am verify` passes

## 5. wallet-service: funds reservation saga

- [ ] 5.1 Add `ReserveFundsService` (design D6) and wire it; verify `ReserveFundsServiceTest` covers reserved (wallet, ledger and outcome written in one transaction), insufficient funds, no wallet, and duplicate delivery → no change and no outcome
- [ ] 5.2 Add outbox persistence (`OutboxEntity`, repository with `lockPending`), `FundsEventMapper` and `OutboxFundsOutcomes`; verify `WalletPersistenceIT` shows a reservation writes wallet, ledger and one `PENDING` outbox row keyed by `betId` whose payload parses as `WalletFundsReservedEvent`, and a forced outbox failure rolls back the wallet and ledger change
- [ ] 5.3 Add `KafkaProducerConfig`, `KafkaTopicsConfig` (`wallet.funds-reserved`, `wallet.funds-rejected`, 3 partitions), `OutboxProperties`, `SchedulingConfig` and `OutboxRelay` (copy of bet-service's, design D7); verify `OutboxRelayTest` (ordered send, mark sent, stop on first failure, recovery) and `ApplicationContextIT` asserting both topics with 3 partitions
- [ ] 5.4 Add `KafkaConsumerConfig` (retry 2 × 1 s, then log and skip; unreadable payloads not retried) and `BetPlacedListener`; verify `BetPlacedListenerTest` maps the event to `ReserveFundsService` and a malformed payload throws a non-retryable exception
- [ ] 5.5 Add `FundsReservationIT` (test acts as bet-service on Kafka, design D12): reserved, insufficient, no wallet, duplicate event, two competing 60-bets on 100, and `not-json` skipped; verify each scenario of `specs/funds-reservation` passes and `./mvnw -pl wallet-service -am verify` passes
- [ ] 5.6 Extend `ArchitectureTest` (application must not depend on adapters; domain and application must not depend on `pl.betstream.events`); verify it passes and fails when a temporary forbidden import is added (then removed)

## 6. bet-service: bet decisions

- [ ] 6.1 Add `ACCEPTED`/`REJECTED` to `BetStatus`, `RejectionReason`, `BetAlreadyDecidedException`, and `Bet.accept()` / `Bet.reject(reason)` with the rejection-reason invariant (design D9); verify `BetTest` covers both transitions from `PENDING`, repeats returning the same instance, contradicting transitions throwing, and the reason invariant in `restore`
- [ ] 6.2 Add `db/migration/V3__bet_decisions.sql` (design D10), `rejectionReason` in `BetEntity`, `PlacedBets.updateStatus`, the `Transactions` port with `SpringTransactions`, and the `AcceptedBets` port with `BetAcceptedEventMapper` + `OutboxAcceptedBets`; verify `BetPersistenceIT` shows V3 applied, status/reason checks, an accepted update writing one `bet.accepted` outbox row keyed by `matchId`, and a stale version failing
- [ ] 6.3 Add the `BetStatusNotifier` port (no-op adapter for now), `UnknownBetException` and `RecordFundsOutcomeService` (design D10), and make `PlaceBetService` notify after a new bet only; verify `RecordFundsOutcomeServiceTest` and `PlaceBetServiceTest` cover every bet application row of design D12
- [ ] 6.4 Add `bet.accepted` to `KafkaTopicsConfig`, `FundsOutcomeListener` (two topics, reason mapping) and make `UnknownBetException` non-retryable; add `wallet.funds-reserved`/`-rejected` topics to the test `TestcontainersConfiguration`; verify `FundsOutcomeListenerTest`, and `ApplicationContextIT` asserts `bet.accepted` with 3 partitions
- [ ] 6.5 Add `rejectionReason` to `BetResponse` (omitted when null, status schema with three values); verify `BetQueryControllersTest` covers accepted and rejected bets in `GET /bets/{id}` and `GET /users/{id}/bets` per the bet-history delta

## 7. bet-service: live status stream (SSE)

- [ ] 7.1 Add `SseBetStatusBroadcaster` (implements `BetStatusNotifier`, replaces the no-op; bounded single-thread dispatch, user filter, removal on completion/timeout/error, heartbeat) and `betstream.stream.*` properties (design D11); verify unit tests cover filtering, removal of a failing emitter, dropping on queue overflow without throwing, and heartbeat comments
- [ ] 7.2 Add `BetStreamController` `GET /bets/stream` with optional `userId` and OpenAPI annotations; verify `@WebMvcTest` covers `text/event-stream`, 400 for a bad `userId`, and `ApplicationContextIT` shows `/v3/api-docs` lists the endpoint with its parameter

## 8. bet-service: saga integration test

- [ ] 8.1 Add `BetSagaIT` (test acts as wallet-service on Kafka, design D12): accepted path with `bet.accepted` keyed by `matchId` and outbox row `SENT`; rejected path with reason and no `bet.accepted`; duplicate and contradicting outcomes; outbox failure leaves the bet `PENDING`; verify each scenario of `specs/bet-acceptance` passes
- [ ] 8.2 Add SSE checks to `BetSagaIT`: a `java.net.http` client on `/bets/stream?userId=U` receives `PENDING` then `ACCEPTED` for U's bet, nothing for another user's bet, and nothing for a duplicate outcome; verify `./mvnw -pl bet-service -am verify` passes

## 9. Full-system check and documentation

- [ ] 9.1 Update `README.md`: running wallet-service; depositing and reading a wallet with `curl`; following a bet from `PENDING` to `ACCEPTED`/`REJECTED` via `GET /bets/{id}` and `curl -N /bets/stream`; inspecting `wallets`/`transactions`/`outbox` in `wallet_db` and the new topics in Kafka UI; the new `betstream.*` settings; "Design decisions" entries for the choreography saga, the append-only ledger, the deferred `processed_events` and its known gap; verify every new command runs as written
- [ ] 9.2 Run odds-feed, bet-service and wallet-service against the Compose stack: deposit 100, place a bet of 30 → `ACCEPTED`, wallet 70/30, `bet.accepted` in Kafka UI keyed by `matchId`; place a bet of 500 → `REJECTED` with `INSUFFICIENT_FUNDS`; a bet for a user without a wallet → `REJECTED` with `WALLET_NOT_FOUND`; both transitions seen on `curl -N /bets/stream`; with `docker compose stop kafka` a new bet stays `PENDING` and completes after `docker compose start kafka` without restarts
- [ ] 9.3 Verify the whole build: `./scripts/verify.sh` exits 0 with unit and integration tests of all modules passing

## Workflow follow-up

- Push to `master` and confirm the CI run is green.
- Archive the change after review (creates `wallet`, `funds-reservation`, `bet-acceptance`, `bet-status-stream` and syncs the `event-contracts`, `outbox-relay` and `bet-history` deltas into main specs).
- Stage 6 picks up `processed_events`, DLT and optimistic-lock retry tuning, closing the gap recorded in design Risks.
