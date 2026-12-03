# Spec Delta

## ADDED Requirements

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

## MODIFIED Requirements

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
