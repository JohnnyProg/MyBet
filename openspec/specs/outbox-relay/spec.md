# outbox-relay Specification

## Purpose

Defines how bet-service delivers the events recorded in its transactional outbox to Kafka: what gets published where, with which key, in which order, and how delivery survives Kafka outages and service restarts without losing events.

## Requirements

### Requirement: Pending outbox records are published
bet-service, wallet-service and settlement-service SHALL each publish every pending record of their own outbox periodically. The interval SHALL be configurable, with a default of 500 ms. Each record SHALL go to the topic stored in it, with its message key and payload unchanged. The record SHALL then be marked as sent, with the time of sending.

#### Scenario: Bet placed reaches Kafka
- **WHEN** a bet is accepted through `POST /bets`
- **THEN** within 10 seconds a message appears on `bet.placed` whose key is the `betId` and whose payload is a valid `BetPlacedEvent` for that bet, and its outbox record is marked sent

#### Scenario: Bet accepted reaches Kafka
- **WHEN** bet-service changes a bet to `ACCEPTED`
- **THEN** within 10 seconds a message appears on `bet.accepted` whose key is the bet's `matchId` and whose payload is a valid `BetAcceptedEvent` for that bet, and its outbox record is marked sent

#### Scenario: Funds outcome reaches Kafka
- **WHEN** wallet-service reserves or rejects the stake of a bet
- **THEN** within 10 seconds a message appears on `wallet.funds-reserved` or `wallet.funds-rejected` whose key is the `betId`, and wallet-service's outbox record is marked sent

#### Scenario: Settlement reaches Kafka
- **WHEN** settlement-service settles a bet
- **THEN** within 10 seconds a message appears on `bet.settled` whose key is the `betId` and whose payload is a valid `BetSettledEvent` for that bet, and settlement-service's outbox record is marked sent

### Requirement: Published only after confirmation
A record SHALL be marked sent only after Kafka has acknowledged the message on all in-sync replicas. A record whose publication fails or is not confirmed within a bounded time SHALL stay pending and be retried on a later run.

#### Scenario: Kafka unavailable
- **GIVEN** Kafka is unreachable
- **WHEN** a bet is accepted, or wallet-service records a funds outcome
- **THEN** the outbox record stays pending, and after Kafka becomes reachable again the message is published and the record marked sent, without restarting the service

### Requirement: At-least-once delivery
Every outbox record SHALL eventually be published at least once while Kafka is reachable. A record MAY be published more than once (e.g. after a crash between publishing and marking it sent); consumers identify duplicates by the payload's `eventId`, which is the same in every copy.

#### Scenario: Restart with pending records
- **GIVEN** pending outbox records exist and the service owning them is stopped
- **WHEN** the service starts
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
When several instances of a service run, a pending record of that service's outbox SHALL be processed by at most one instance at a time.

#### Scenario: Two relays
- **GIVEN** two relays of the same service running concurrently against the same database
- **WHEN** 100 pending records exist
- **THEN** every record is published, and no record is published by both relays in the same run

### Requirement: Topic exists before publishing
Each producing service SHALL create the topics it publishes at startup if missing, with 3 partitions, and leave an existing topic unchanged:
- bet-service creates `bet.placed` and `bet.accepted`;
- wallet-service creates `wallet.funds-reserved` and `wallet.funds-rejected`;
- settlement-service creates `bet.settled`.

#### Scenario: Fresh broker
- **GIVEN** a broker with automatic topic creation disabled and none of these topics
- **WHEN** bet-service, wallet-service and settlement-service start
- **THEN** `bet.placed`, `bet.accepted`, `wallet.funds-reserved`, `wallet.funds-rejected` and `bet.settled` exist with 3 partitions each

### Requirement: Broker outage does not lose events
While Kafka is unreachable, business writes that emit events (e.g. placing a bet) SHALL still succeed and their outbox records SHALL stay pending. Once Kafka is reachable again, every pending record SHALL be published without restarting the service.

#### Scenario: Bet placed during a Kafka outage
- **GIVEN** Kafka is unreachable
- **WHEN** a bet is posted
- **THEN** the response is HTTP 202, the bet is stored `PENDING` and its outbox record stays pending

#### Scenario: Kafka recovers
- **GIVEN** a bet was placed while Kafka was unreachable
- **WHEN** Kafka is reachable again
- **THEN** within 30 seconds its `bet.placed` message appears on Kafka and the outbox record is marked sent
