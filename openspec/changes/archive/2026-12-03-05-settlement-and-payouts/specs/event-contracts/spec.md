# Spec Delta

## ADDED Requirements

### Requirement: Bet settled event
A `BetSettledEvent` SHALL carry:
- `eventId`, `betId`, `userId` and `matchId` (UUIDs);
- `outcome`, which is `WON` or `LOST`;
- `payout`, a decimal with at most 2 decimal places, normalised to 2 decimal places;
- `occurredAt`.

A `WON` event SHALL have a payout greater than 0. A `LOST` event SHALL have a payout of exactly 0.

#### Scenario: Valid won event
- **WHEN** an event is created with outcome `WON` and payout 105
- **THEN** the event exposes outcome `WON` and payout 105.00

#### Scenario: Valid lost event
- **WHEN** an event is created with outcome `LOST` and payout 0
- **THEN** the event exposes outcome `LOST` and payout 0.00

#### Scenario: Payout inconsistent with outcome is rejected
- **WHEN** an event is created with outcome `WON` and payout 0, or outcome `LOST` and payout 10
- **THEN** creation fails with an error naming `payout`

#### Scenario: Invalid payout is rejected
- **WHEN** an event is created with payout -1 or 1.005
- **THEN** creation fails with an error naming `payout`

#### Scenario: Unknown or missing outcome is rejected
- **WHEN** a payload with outcome `VOID` or without an outcome is deserialized
- **THEN** deserialization fails with an error naming `outcome`

#### Scenario: Missing field is rejected
- **WHEN** an event is created without `betId`
- **THEN** creation fails with an error naming `betId`

### Requirement: Settlement topic and message key
Bet settled events SHALL be published to topic `bet.settled`, keyed by the event's `betId` as a string, so all events of one bet reach their consumers in order.

#### Scenario: Settlements keyed by bet id
- **WHEN** any `bet.settled` message is read
- **THEN** its key equals the `betId` field of its payload

### Requirement: Bet settled wire format
A `BetSettledEvent` SHALL follow the JSON wire format of all events. Its `outcome` SHALL be a JSON string and its `payout` a JSON number. It SHALL survive a serialize → deserialize round trip unchanged.

#### Scenario: Round trip
- **WHEN** a `BetSettledEvent` is serialized to JSON and deserialized again
- **THEN** the result equals the original event

#### Scenario: Documented bet settled example parses
- **WHEN** the JSON `{"eventId":"…","betId":"…","userId":"…","matchId":"…","outcome":"WON","payout":105.00,"occurredAt":"2026-12-03T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** a `BetSettledEvent` with outcome `WON` and payout 105.00 is produced, and serializing it yields the same JSON
