# Spec Delta

## Purpose

Defines how odds-feed, bet-service, wallet-service and settlement-service record and export traces, and how the W3C trace context crosses HTTP, Kafka and the transactional outbox, so that one bet can be followed through every service as a single distributed trace.

## ADDED Requirements

### Requirement: Spans exported over OTLP
Every application service SHALL export its spans over OTLP. The export endpoint SHALL be configurable, defaulting to the local collector on the host. In the local stack every span SHALL be sampled. Each span SHALL carry the service's name.

#### Scenario: Service visible in the trace backend
- **GIVEN** the full stack is running
- **WHEN** a request is made to any endpoint of bet-service
- **THEN** within 30 seconds the trace backend holds a trace containing a span whose service name is `bet-service`

### Requirement: Tracing never affects business behavior
An unreachable or failing trace exporter SHALL NOT fail, delay noticeably or change the result of any request or event processing. Spans that cannot be exported MAY be dropped.

#### Scenario: Collector down
- **GIVEN** the collector is stopped
- **WHEN** a user posts a bet
- **THEN** the response is `202 Accepted` and the bet goes through the saga as usual

### Requirement: Trace context accepted over HTTP
Every HTTP endpoint SHALL continue the trace given by an incoming W3C `traceparent` header, and SHALL start a new trace when the header is absent.

#### Scenario: Caller-supplied trace
- **WHEN** a client posts a bet with a valid `traceparent` header for trace T
- **THEN** the server span of that request belongs to trace T

### Requirement: Trace context propagated over Kafka
Every message a service publishes to Kafka SHALL carry a W3C `traceparent` header for the trace active when it was produced (for outbox records: the trace that wrote the record). Every listener SHALL process a message as a continuation of the trace in its `traceparent` header.

#### Scenario: Simulator event
- **WHEN** odds-feed publishes an `odds.updated` message
- **THEN** the message has a `traceparent` header, and bet-service's processing span for it belongs to the same trace

#### Scenario: Message without trace header
- **WHEN** a listener receives a message without a `traceparent` header
- **THEN** it processes the message normally in a new trace

### Requirement: One connected trace per bet saga
Placing a bet SHALL produce one trace spanning the whole acceptance saga: the `POST /bets` request in bet-service, publication of `bet.placed`, its processing in wallet-service, publication of the funds outcome, its processing in bet-service, publication of `bet.accepted` and its processing in settlement-service.

#### Scenario: Accepted bet traced end to end
- **GIVEN** the full stack is running and the user's wallet has enough funds
- **WHEN** the user posts a bet and it becomes `ACCEPTED`
- **THEN** within 30 seconds the trace backend holds one trace, with the `POST /bets` server span as its root, that contains spans of bet-service, wallet-service and settlement-service, including the processing of `bet.placed`, `wallet.funds-reserved` and `bet.accepted`

#### Scenario: Rejected bet traced end to end
- **GIVEN** the user's wallet has insufficient funds
- **WHEN** the user posts a bet and it becomes `REJECTED`
- **THEN** one trace rooted at the `POST /bets` server span contains the processing of `bet.placed` in wallet-service and of `wallet.funds-rejected` in bet-service

### Requirement: Dead-lettered messages keep their trace
A message published to a dead-letter topic SHALL carry the `traceparent` of the trace in which processing of the original message failed.

#### Scenario: Unreadable payload
- **WHEN** a listener dead-letters a message that arrived with trace T
- **THEN** the message on `<topic>.DLT` carries a `traceparent` header of trace T

### Requirement: Logs correlated with traces
Every log line written while a span is active SHALL include the current trace id and span id.

#### Scenario: Log of a bet request
- **WHEN** bet-service logs while handling `POST /bets` in trace T
- **THEN** the log line contains the trace id of T
