# bet-status-stream Specification

## Purpose

Defines `GET /bets/stream`, a Server-Sent Events stream that lets clients see bets change status live (placed, accepted, rejected) instead of polling `GET /bets/{id}`.

## Requirements

### Requirement: Live bet status events
`GET /bets/stream` SHALL answer HTTP 200 with `Content-Type: text/event-stream` and keep the connection open. Each time a bet is placed or changes status after the client connected, the client SHALL receive an event named `bet-status` whose id is the bet id and whose data is the bet as JSON, in the same shape as `GET /bets/{id}`.

#### Scenario: Bet accepted while connected
- **GIVEN** a client is connected to `GET /bets/stream`
- **WHEN** a bet B is placed and later accepted
- **THEN** the client receives a `bet-status` event for B with status `PENDING`, then one with status `ACCEPTED`

#### Scenario: Bet rejected while connected
- **GIVEN** a client is connected to `GET /bets/stream`
- **WHEN** a pending bet B is rejected for insufficient funds
- **THEN** the client receives a `bet-status` event for B with status `REJECTED` and rejection reason `INSUFFICIENT_FUNDS`

### Requirement: Filter by user
`GET /bets/stream?userId={id}` SHALL deliver only events of that user's bets; without `userId` the stream SHALL deliver events of all bets. A non-UUID `userId` SHALL be answered HTTP 400 with a problem-details body.

#### Scenario: Other user's bet
- **GIVEN** a client is connected to `GET /bets/stream?userId=U`
- **WHEN** a bet of user V changes status
- **THEN** the client receives no event for it

### Requirement: Only changes are announced
A status event SHALL be sent only after the change is committed, and only for actual changes: a repeated outcome that leaves a bet's status unchanged and a replayed `POST /bets` SHALL NOT produce an event. Events from before the client connected SHALL NOT be replayed.

#### Scenario: Duplicate wallet event
- **GIVEN** a client is connected and bet B is already `ACCEPTED`
- **WHEN** the same `wallet.funds-reserved` event for B is consumed again
- **THEN** the client receives no new event for B

### Requirement: Stream failures never affect bets
A slow, broken or disconnected stream client SHALL NOT cause a bet placement or status change to fail or be delayed, and disconnected clients SHALL stop receiving events and be forgotten by the server.

#### Scenario: Client disconnects
- **GIVEN** a client connected to `GET /bets/stream` and closed the connection
- **WHEN** a bet changes status
- **THEN** the change is stored normally and no error reaches the caller or the Kafka consumer

### Requirement: Connection kept alive
While no bet changes, the server SHALL send an SSE comment at a fixed interval (default 15 seconds) so intermediaries do not close an idle connection.

#### Scenario: Idle stream
- **GIVEN** a client is connected
- **WHEN** no bet changes for 20 seconds
- **THEN** the client receives at least one keep-alive comment and the connection stays open

### Requirement: Documented stream
The OpenAPI description at `/v3/api-docs` SHALL include `GET /bets/stream` with its `userId` query parameter and the `text/event-stream` response.

#### Scenario: Stream documented
- **WHEN** a client fetches `/v3/api-docs`
- **THEN** it contains `GET /bets/stream` with the `userId` parameter
