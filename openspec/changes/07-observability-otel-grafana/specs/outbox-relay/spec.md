# Spec Delta

## ADDED Requirements

### Requirement: Outbox records carry the trace context
When bet-service, wallet-service or settlement-service writes an outbox record while a trace is active, the record SHALL store that trace's W3C context, in the same transaction as the record. A record written with no active trace SHALL store none.

#### Scenario: Bet placed within a request trace
- **WHEN** a client posts a bet in trace T
- **THEN** the `bet.placed` outbox record stores a trace context of trace T

#### Scenario: Funds outcome within a consumer trace
- **WHEN** wallet-service processes a `bet.placed` message of trace T
- **THEN** its funds outcome outbox record stores a trace context of trace T

### Requirement: Published records continue their stored trace
The relay SHALL publish each record whose stored trace context is present as part of that trace: the Kafka message SHALL carry a `traceparent` header of the stored trace, through a publish span whose parent is the stored context. A record without a stored context SHALL be published as before, in a new trace. Restoring a trace context SHALL NOT change the topic, key, payload, order or delivery guarantees of a record.

#### Scenario: Context restored by the relay
- **GIVEN** a pending `bet.placed` record storing a context of trace T
- **WHEN** the relay publishes it
- **THEN** the message on `bet.placed` carries a `traceparent` header of trace T, and its payload equals the stored payload

#### Scenario: Context restored after a Kafka outage
- **GIVEN** a bet was posted in trace T while Kafka was unreachable
- **WHEN** Kafka becomes reachable and the relay publishes the record
- **THEN** the message carries a `traceparent` header of trace T

#### Scenario: Records written before this change
- **GIVEN** a pending record without a stored trace context
- **WHEN** the relay publishes it
- **THEN** the message is published with its stored topic, key and payload, and the record is marked sent

#### Scenario: Unreadable stored context
- **GIVEN** a pending record whose stored trace context is malformed
- **WHEN** the relay publishes it
- **THEN** the message is published in a new trace and the record is marked sent
