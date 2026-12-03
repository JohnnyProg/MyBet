# outbox-relay Specification

## Purpose

Defines how bet-service delivers the events recorded in its transactional outbox to Kafka: what gets published where, with which key, in which order, and how delivery survives Kafka outages and service restarts without losing events.

## Requirements

### Requirement: Pending outbox records are published
bet-service SHALL periodically (interval configurable, default 500 ms) publish every pending outbox record to the topic stored in the record, with the record's message key and payload unchanged, and then mark the record as sent with the time of sending.

#### Scenario: Bet placed reaches Kafka
- **WHEN** a bet is accepted through `POST /bets`
- **THEN** within 10 seconds a message appears on `bet.placed` whose key is the `betId` and whose payload is a valid `BetPlacedEvent` for that bet, and its outbox record is marked sent

### Requirement: Published only after confirmation
A record SHALL be marked sent only after Kafka has acknowledged the message on all in-sync replicas. A record whose publication fails or is not confirmed within a bounded time SHALL stay pending and be retried on a later run.

#### Scenario: Kafka unavailable
- **GIVEN** Kafka is unreachable
- **WHEN** a bet is accepted
- **THEN** its outbox record stays pending, and after Kafka becomes reachable again the message is published and the record marked sent, without restarting bet-service

### Requirement: At-least-once delivery
Every outbox record SHALL eventually be published at least once while Kafka is reachable. A record MAY be published more than once (e.g. after a crash between publishing and marking it sent); consumers identify duplicates by the payload's `eventId`, which is the same in every copy.

#### Scenario: Restart with pending records
- **GIVEN** pending outbox records exist and bet-service is stopped
- **WHEN** bet-service starts
- **THEN** the records are published and marked sent

#### Scenario: Duplicate copy
- **WHEN** a record is published twice
- **THEN** both messages carry the same `eventId` and payload

### Requirement: Order per key
Records with the same message key SHALL be published in the order they were created. When a record fails to publish, records created after it SHALL NOT be published in that run.

#### Scenario: Failure stops the run
- **GIVEN** pending records A, then B
- **WHEN** publishing A fails
- **THEN** B is not published before A

### Requirement: Single publisher per record
When several bet-service instances run, a pending record SHALL be processed by at most one instance at a time.

#### Scenario: Two relays
- **GIVEN** two relays running concurrently against the same `bet_db`
- **WHEN** 100 pending records exist
- **THEN** every record is published, and no record is published by both relays in the same run

### Requirement: Topic exists before publishing
Topic `bet.placed` SHALL be created by bet-service, as its producer, at startup if missing, with 3 partitions; an existing topic SHALL be left unchanged.

#### Scenario: Fresh broker
- **GIVEN** a broker with automatic topic creation disabled and no `bet.placed` topic
- **WHEN** bet-service starts
- **THEN** `bet.placed` exists with 3 partitions
