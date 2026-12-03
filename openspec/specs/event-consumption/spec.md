# event-consumption Specification

## Purpose

TBD - created by archiving change 06-resilience-idempotency-dlt. Update Purpose after archive.

## Requirements

### Requirement: Processed events recorded per service
bet-service, wallet-service and settlement-service SHALL each keep a `processed_events` table in their own database with `event_id` (UUID, primary key) and `processed_at` (timestamp). Every consumed event that a service applies SHALL be recorded there by its `eventId` in the same database transaction as the changes it causes, so the record and the changes are committed together or not at all.

#### Scenario: Applied event recorded with its changes
- **WHEN** wallet-service applies a `bet.placed` event with `eventId` E
- **THEN** after the transaction commits, `processed_events` holds E and the wallet change, ledger entry and outbox record exist

#### Scenario: Failed processing records nothing
- **GIVEN** processing of a `bet.placed` event with `eventId` E fails after the wallet was changed in the transaction
- **WHEN** the transaction rolls back
- **THEN** `processed_events` does not hold E and no wallet change remains, so the redelivered event is processed again

### Requirement: Duplicate events have no effect
An event whose `eventId` is already recorded in the consuming service's `processed_events` SHALL change nothing in that service: no balance, ledger, bet, match, projection, settlement or outbox change, and no live-client notification. This SHALL hold also when two copies of the same event are processed at the same time.

#### Scenario: Same event delivered twice
- **GIVEN** an event with `eventId` E was applied
- **WHEN** a message with the same `eventId` E is consumed again
- **THEN** nothing changes and no event is published or announced because of it

#### Scenario: Concurrent copies
- **WHEN** two copies of an event with `eventId` E are processed at the same time
- **THEN** exactly one is applied and `processed_events` holds E once

### Requirement: Consumers covered
Idempotent processing by `eventId` SHALL apply to every Kafka consumer of bet-service (`match.events`, `odds.updated`, `wallet.funds-*`, `bet.settled`), wallet-service (`bet.placed`, `bet.settled`) and settlement-service (`bet.accepted`, `match.events`). Events ignored by type, writing nothing, need not be recorded. Existing business-level repeat guards SHALL remain.

#### Scenario: Odds update recorded
- **WHEN** bet-service applies an `odds.updated` event with `eventId` E
- **THEN** `bet_db.processed_events` holds E and the odds are cached

#### Scenario: Ignored event type
- **WHEN** settlement-service consumes a `STARTED` match event
- **THEN** nothing is written to `settlement_db`

### Requirement: Retry with exponential backoff
A message whose processing fails with a transient error SHALL be retried by the consuming service with exponentially growing pauses, a bounded number of times, before it is given up on. The number of retries and the pauses SHALL be configurable. While a message is retried, later messages of the same partition wait; other partitions continue.

#### Scenario: Transient failure heals
- **GIVEN** the first processing attempt of an event fails with a transient error
- **WHEN** a retry succeeds
- **THEN** the event is applied once and nothing is sent to a dead-letter topic

### Requirement: Dead-letter topics
A message that still fails after the configured retries SHALL be published to `<topic>.DLT` with its original key and payload and headers naming the original topic, partition, offset, consumer group and exception, and then skipped, so later messages of the partition are processed. It SHALL change nothing in the consuming service. Each service SHALL create the dead-letter topics of the topics it consumes if missing.

#### Scenario: Poison pill after retries
- **GIVEN** processing of a `bet.placed` event fails with a transient error on every attempt
- **WHEN** wallet-service has retried it the configured number of times
- **THEN** the message is published to `bet.placed.DLT` with its original key and payload, nothing about it is stored in `wallet_db`, and the next message of the partition is processed

#### Scenario: Dead-letter topics exist
- **WHEN** a service starts against a broker without its dead-letter topics
- **THEN** `<topic>.DLT` exists for every topic it consumes

### Requirement: Permanent failures skip the retries
A message whose failure retrying cannot fix SHALL be published to `<topic>.DLT` at once, without retries: a payload that cannot be read or violates the event contract, and an outcome or settlement for a bet the service does not know (bet-service) or whose stake was never reserved (wallet-service).

#### Scenario: Malformed payload sent at once
- **WHEN** a message `not-json` arrives on a consumed topic
- **THEN** it is published to `<topic>.DLT` without retries and the next message is processed
