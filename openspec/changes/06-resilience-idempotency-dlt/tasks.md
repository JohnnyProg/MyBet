## 1. wallet-service: processed_events

- [x] 1.1 Flyway `V3__processed_events.sql` in wallet_db (`event_id uuid PK`, `processed_at timestamptz NOT NULL`)
- [x] 1.2 Port `application.port.out.ProcessedEvents` + `JdbcProcessedEvents` adapter (`INSERT … ON CONFLICT DO NOTHING`, `@Transactional(MANDATORY)`) + `InMemoryProcessedEvents` test fake joined to `InMemoryTransactions`
- [x] 1.3 `ReserveFunds.reserve(eventId, …)` / `SettleFunds.settle(eventId, …)`: mark first inside the transaction, `DUPLICATE_EVENT` outcome; update listeners, wiring and unit tests (duplicate + rollback cases)
- [x] 1.4 Persistence IT for `JdbcProcessedEvents` (first insert true, repeat false, requires a transaction)

## 2. wallet-service: optimistic-lock retry

- [x] 2.1 Add `spring-retry` dependency; `WalletRetryConfig` (`RetryTemplate`, jittered exponential backoff, retry on `ConcurrentWalletUpdateException` / `OptimisticLockingFailureException`) with `betstream.wallet.conflict-retry.*` properties
- [x] 2.2 Expose `ReserveFunds`, `SettleFunds`, `Deposit` port beans as retrying decorators; unit test the decorator (retries conflicts, not other errors, bounded)

## 3. wallet-service: DLT error handling

- [x] 3.1 `ConsumerRetryProperties` (`betstream.kafka.consumer.retry.*`), `KafkaConsumerConfig` with `ExponentialBackOffWithMaxRetries` + `DeadLetterPublishingRecoverer` → `<topic>.DLT`; non-retryable list kept
- [x] 3.2 Declare `bet.placed.DLT` and `bet.settled.DLT` topics; Redis timeouts in application.yml; `Retry-After` on 503
- [x] 3.3 Update existing ITs (malformed/unknown → DLT) and context IT (DLT topics exist)

## 4. bet-service: processed_events

- [x] 4.1 Flyway `V5__processed_events.sql` in bet_db; `ProcessedEvents` port, `JdbcProcessedEvents` adapter, in-memory fake
- [x] 4.2 `RecordFundsOutcome` and `RecordSettlement` take `eventId` (duplicate: no change, no notify; settlement still heals leaderboard)
- [x] 4.3 `RecordMatchEvent` (now transactional) and `UpdateOdds` (transaction around Redis CAS) take `eventId`
- [x] 4.4 Update listeners, wiring, unit tests

## 5. bet-service: DLT error handling and Redis fail-closed

- [x] 5.1 `ConsumerRetryProperties`, `KafkaConsumerConfig` with backoff + DLT; DLT topics for all five consumed topics
- [x] 5.2 Redis command/connect timeouts; `Retry-After` on 503 problem details
- [x] 5.3 Update existing ITs (skips → DLT; duplicate by eventId)

## 6. settlement-service: processed_events and DLT

- [x] 6.1 Flyway `V2__processed_events.sql`; port, adapter, fake
- [x] 6.2 `RecordAcceptedBet.accepted(eventId, …)`, `SettleMatch.finished(eventId, …)`; listeners, wiring, unit tests
- [x] 6.3 `ConsumerRetryProperties`, `KafkaConsumerConfig` with backoff + DLT; DLT topics; update ITs

## 7. Resilience Testcontainers suite

- [x] 7.1 wallet `ResilienceIT`: duplicate `BetPlacedEvent`, duplicate `BetSettledEvent`, parallel bets never overdraw, poison pill → `bet.placed.DLT` after retries
- [x] 7.2 bet `KafkaOutageIT`: bet placed while Kafka is paused is delivered after recovery
- [x] 7.3 bet `RedisOutageIT`: POST /bets and GET odds fail closed fast with 503 + Retry-After; recovery without restart

## 8. Documentation and verification

- [x] 8.1 `docs/DESIGN_DECISIONS.md` (Redis fail-closed trade-off, processed_events, DLT, retries); README link; update listener Javadocs mentioning "Stage 6"
- [x] 8.2 Full `./mvnw verify` green; `openspec validate --strict`
