# Spec Delta

## ADDED Requirements

### Requirement: Bet placed event
A `BetPlacedEvent` SHALL carry `eventId`, `betId`, `userId` and `matchId` (UUIDs), `selection` (`1`, `X` or `2`), `stake` (decimal greater than 0, at most 2 decimal places), `odds` (decimal of at least `1.01`) and `occurredAt`. Stake and odds SHALL be normalised to 2 decimal places, so `50` and `50.00` make equal events.

#### Scenario: Valid bet placed event
- **WHEN** an event is created with selection `1`, stake 50 and odds 2.1
- **THEN** the event exposes selection `1`, stake 50.00 and odds 2.10

#### Scenario: Invalid selection is rejected
- **WHEN** an event is created with selection `12`
- **THEN** creation fails with an error naming the selection

#### Scenario: Invalid stake or odds is rejected
- **WHEN** an event is created with stake 0, stake 1.005 or odds 1.00
- **THEN** creation fails with an error naming the invalid value

#### Scenario: Missing field is rejected
- **WHEN** an event is created without `betId`
- **THEN** creation fails with an error naming `betId`

## MODIFIED Requirements

### Requirement: Topics and message keys
Match lifecycle events SHALL be published to topic `match.events` and odds updates to `odds.updated`. Every message on these topics SHALL use the event's `matchId`, as a string, as its key, so all events of one match go to one partition in order. Bet placed events SHALL be published to topic `bet.placed` with the event's `betId`, as a string, as key, so all events of one bet go to one partition in order.

#### Scenario: Key is the match id
- **WHEN** any `match.events` or `odds.updated` message is read
- **THEN** its key equals the `matchId` field of its payload

#### Scenario: Key is the bet id
- **WHEN** any `bet.placed` message is read
- **THEN** its key equals the `betId` field of its payload

### Requirement: JSON wire format
Payloads SHALL be UTF-8 JSON objects using the field names above. Timestamps SHALL be ISO-8601 UTC strings and prices and amounts JSON numbers. Payloads SHALL NOT contain type headers or class names, so consumers need no shared class hierarchy. Every event SHALL survive a serialize → deserialize round trip unchanged.

#### Scenario: Round trip
- **WHEN** a `MatchEvent`, `OddsUpdatedEvent` or `BetPlacedEvent` is serialized to JSON and deserialized again
- **THEN** the result equals the original event

#### Scenario: Documented example parses
- **WHEN** the JSON `{"eventId":"…","matchId":"…","market":"1X2","odds":{"1":2.10,"X":3.40,"2":3.00},"version":17,"occurredAt":"2026-12-02T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** an `OddsUpdatedEvent` with version 17 and price 2.10 for `1` is produced

#### Scenario: Documented bet placed example parses
- **WHEN** the JSON `{"eventId":"…","betId":"…","userId":"…","matchId":"…","selection":"1","stake":50.00,"odds":2.10,"occurredAt":"2026-12-02T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** a `BetPlacedEvent` with stake 50.00 and odds 2.10 on selection `1` is produced, and serializing it yields the same JSON

#### Scenario: Timestamps are readable strings
- **WHEN** an event is serialized
- **THEN** `occurredAt` appears as a string such as `"2026-12-02T12:00:00Z"`, not as a number
