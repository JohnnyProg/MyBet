# event-contracts Specification

## Purpose

Defines the Kafka event contracts that BetStream services exchange: which topics exist, how messages are keyed, which fields each payload carries, and the JSON wire format producers and consumers agree on.

## Requirements

### Requirement: Match lifecycle event
A `MatchEvent` SHALL carry `eventId` (UUID), `matchId` (UUID), `type` (`CREATED`, `STARTED` or `FINISHED`), `homeTeam`, `awayTeam`, `kickoffAt` and `occurredAt`. A consumer can rebuild the whole match from any single event. `result` (`1`, `X` or `2`) SHALL be present on `FINISHED` and absent on other types.

#### Scenario: Finished event carries the result
- **WHEN** a `FINISHED` event is created with result `X`
- **THEN** the event exposes result `X` together with the match's teams and kickoff time

#### Scenario: Finished event without result is rejected
- **WHEN** a `FINISHED` event is created without a result
- **THEN** creation fails with an error naming the missing result

#### Scenario: Result on a non-finished event is rejected
- **WHEN** a `STARTED` event is created with result `1`
- **THEN** creation fails with an error stating that only finished matches have a result

### Requirement: Odds update event
An `OddsUpdatedEvent` SHALL carry `eventId` (UUID), `matchId` (UUID), `market` (`1X2`), `odds` with exactly the selections `1`, `X` and `2`, a positive `version`, and `occurredAt`. Each price SHALL be a decimal of at least `1.01`.

#### Scenario: Valid odds update
- **WHEN** an event is created for market `1X2` with odds `1`: 2.10, `X`: 3.40, `2`: 3.00 and version 17
- **THEN** the event exposes those three prices and version 17

#### Scenario: Missing selection is rejected
- **WHEN** an event is created with odds only for `1` and `2`
- **THEN** creation fails with an error naming the missing selection `X`

#### Scenario: Invalid price or version is rejected
- **WHEN** an event is created with a price of 1.00 or a version of 0
- **THEN** creation fails with an error naming the invalid value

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

### Requirement: Events are immutable
Event objects SHALL NOT change after creation, including their odds collection.

#### Scenario: Source map changed after creation
- **GIVEN** an `OddsUpdatedEvent` created from a mutable map of odds
- **WHEN** the original map is modified afterwards
- **THEN** the event still returns the original odds

#### Scenario: Odds cannot be modified through the event
- **WHEN** code tries to put a new entry into the event's odds
- **THEN** the operation is rejected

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
- **WHEN** a `MatchEvent`, `OddsUpdatedEvent`, `BetPlacedEvent`, `WalletFundsReservedEvent`, `WalletFundsRejectedEvent` or `BetAcceptedEvent` is serialized to JSON and deserialized again
- **THEN** the result equals the original event

#### Scenario: Documented example parses
- **WHEN** the JSON `{"eventId":"…","matchId":"…","market":"1X2","odds":{"1":2.10,"X":3.40,"2":3.00},"version":17,"occurredAt":"2026-12-02T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** an `OddsUpdatedEvent` with version 17 and price 2.10 for `1` is produced

#### Scenario: Documented bet placed example parses
- **WHEN** the JSON `{"eventId":"…","betId":"…","userId":"…","matchId":"…","selection":"1","stake":50.00,"odds":2.10,"occurredAt":"2026-12-02T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** a `BetPlacedEvent` with stake 50.00 and odds 2.10 on selection `1` is produced, and serializing it yields the same JSON

#### Scenario: Documented funds reserved example parses
- **WHEN** the JSON `{"eventId":"…","betId":"…","userId":"…","amount":30.00,"occurredAt":"2026-12-03T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** a `WalletFundsReservedEvent` with amount 30.00 is produced, and serializing it yields the same JSON

#### Scenario: Documented funds rejected example parses
- **WHEN** the JSON `{"eventId":"…","betId":"…","userId":"…","amount":30.00,"reason":"INSUFFICIENT_FUNDS","occurredAt":"2026-12-03T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** a `WalletFundsRejectedEvent` with amount 30.00 and reason `INSUFFICIENT_FUNDS` is produced, and serializing it yields the same JSON

#### Scenario: Documented bet accepted example parses
- **WHEN** the JSON `{"eventId":"…","betId":"…","userId":"…","matchId":"…","selection":"1","stake":50.00,"odds":2.10,"occurredAt":"2026-12-03T12:00:00Z"}` (with valid UUIDs) is deserialized
- **THEN** a `BetAcceptedEvent` with stake 50.00 and odds 2.10 on selection `1` is produced, and serializing it yields the same JSON

#### Scenario: Timestamps are readable strings
- **WHEN** an event is serialized
- **THEN** `occurredAt` appears as a string such as `"2026-12-02T12:00:00Z"`, not as a number

### Requirement: Tolerant reader
Consumers SHALL ignore payload fields they do not know, so producers can add optional fields without breaking existing consumers.

#### Scenario: Unknown field
- **WHEN** a payload containing an extra field `"source":"simulator"` is deserialized
- **THEN** deserialization succeeds and the known fields are populated

#### Scenario: Malformed payload
- **WHEN** a payload that is not valid JSON, or that violates the rules above, is deserialized
- **THEN** deserialization fails with an error instead of producing a partial event

### Requirement: Funds reserved event
A `WalletFundsReservedEvent` SHALL carry `eventId`, `betId` and `userId` (UUIDs), `amount` (the reserved stake: decimal greater than 0, at most 2 decimal places, normalised to 2 decimal places) and `occurredAt`.

#### Scenario: Valid funds reserved event
- **WHEN** an event is created with amount 30
- **THEN** the event exposes amount 30.00

#### Scenario: Invalid amount is rejected
- **WHEN** an event is created with amount 0 or 1.005
- **THEN** creation fails with an error naming `amount`

#### Scenario: Missing field is rejected
- **WHEN** an event is created without `betId`
- **THEN** creation fails with an error naming `betId`

### Requirement: Funds rejected event
A `WalletFundsRejectedEvent` SHALL carry `eventId`, `betId` and `userId` (UUIDs), `amount` (the requested stake, same rules as in the funds reserved event), `reason` and `occurredAt`. `reason` SHALL be `INSUFFICIENT_FUNDS` or `WALLET_NOT_FOUND`.

#### Scenario: Valid funds rejected event
- **WHEN** an event is created with amount 30 and reason `INSUFFICIENT_FUNDS`
- **THEN** the event exposes amount 30.00 and reason `INSUFFICIENT_FUNDS`

#### Scenario: Unknown reason is rejected
- **WHEN** an event is created with reason `NO_MONEY` or without a reason
- **THEN** creation fails with an error naming `reason`

### Requirement: Bet accepted event
A `BetAcceptedEvent` SHALL carry `eventId`, `betId`, `userId` and `matchId` (UUIDs), `selection` (`1`, `X` or `2`), `stake` (decimal greater than 0, at most 2 decimal places), `odds` (decimal of at least `1.01`) and `occurredAt`, with stake and odds normalised to 2 decimal places — the accepted bet as settlement needs it.

#### Scenario: Valid bet accepted event
- **WHEN** an event is created with selection `X`, stake 50 and odds 3.4
- **THEN** the event exposes selection `X`, stake 50.00 and odds 3.40

#### Scenario: Invalid values are rejected
- **WHEN** an event is created with selection `12`, stake 0 or odds 1.00
- **THEN** creation fails with an error naming the invalid value

### Requirement: Saga topics and message keys
Funds reserved events SHALL be published to `wallet.funds-reserved` and funds rejected events to `wallet.funds-rejected`, both keyed by the event's `betId` as a string. Bet accepted events SHALL be published to `bet.accepted`, keyed by the event's `matchId` as a string, so all accepted bets of one match reach their consumer in order.

#### Scenario: Wallet outcomes keyed by bet id
- **WHEN** any `wallet.funds-reserved` or `wallet.funds-rejected` message is read
- **THEN** its key equals the `betId` field of its payload

#### Scenario: Accepted bets keyed by match id
- **WHEN** any `bet.accepted` message is read
- **THEN** its key equals the `matchId` field of its payload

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
