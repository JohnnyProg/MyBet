# bet-settlement Specification

## Purpose

Defines settlement-service: it keeps its own projection of accepted bets and settles every accepted bet of a finished match. Each bet is settled exactly once with a correct payout, and the outcome is announced on `bet.settled`.

## Requirements

### Requirement: Accepted bet projection
When settlement-service consumes a `bet.accepted` event, it SHALL store the bet (`betId`, `userId`, `matchId`, `selection`, `stake`, `odds`) in its own database. Consuming the same bet again SHALL leave exactly one stored copy, unchanged.

#### Scenario: Bet accepted
- **WHEN** a `bet.accepted` event for bet B on match M with stake 50.00 and odds 2.10 is consumed
- **THEN** `settlement_db` holds one accepted bet B for match M with stake 50.00 and odds 2.10

#### Scenario: Duplicate bet accepted event
- **GIVEN** bet B is already in the projection
- **WHEN** a `bet.accepted` event for B is consumed again
- **THEN** the projection still holds exactly one row for B

### Requirement: Bets settled when the match finishes
When settlement-service consumes a `match.events` event of type `FINISHED` for match M, it SHALL settle every accepted bet of M that is not settled yet. A bet SHALL be `WON` when its selection equals the match result, and `LOST` otherwise.

#### Scenario: Winners and losers
- **GIVEN** accepted bets A (selection `1`, stake 50.00, odds 2.10) and B (selection `2`, stake 20.00, odds 3.00) on match M
- **WHEN** a `FINISHED` event for M with result `1` is consumed
- **THEN** A is settled `WON` with payout 105.00 and B is settled `LOST` with payout 0.00

#### Scenario: Match without bets
- **WHEN** a `FINISHED` event for a match without accepted bets is consumed
- **THEN** no settlement is stored and no `bet.settled` message is published

#### Scenario: Other match events ignored
- **WHEN** a `CREATED` or `STARTED` event for match M is consumed
- **THEN** no bet of M is settled

### Requirement: Payout calculation
A `WON` bet's payout SHALL be `stake × odds`, computed exactly in decimal and truncated to 2 decimal places (rounded toward zero). A `LOST` bet's payout SHALL be 0.00. Binary floating point SHALL NOT be used.

#### Scenario: Exact product
- **WHEN** a bet with stake 50.00 and odds 2.10 wins
- **THEN** its payout is 105.00

#### Scenario: Fractions of a cent are truncated
- **WHEN** a bet with stake 33.33 and odds 1.55 wins (exact product 51.6615)
- **THEN** its payout is 51.66

#### Scenario: Truncation never rounds up
- **WHEN** a bet with stake 0.99 and odds 1.01 wins (exact product 0.9999)
- **THEN** its payout is 0.99

#### Scenario: Large amounts keep precision
- **WHEN** a bet with stake 999999.99 and odds 1000.00 wins
- **THEN** its payout is 999999990.00

### Requirement: Each bet settled once
A bet SHALL be settled at most once, whatever the delivery order or the number of times events are delivered. A settled bet's outcome and payout SHALL never change.

#### Scenario: Duplicate finished event
- **GIVEN** match M finished and its bets were settled
- **WHEN** the same `FINISHED` event for M is consumed again
- **THEN** no settlement changes and no further `bet.settled` message is published

### Requirement: Late accepted bet settled immediately
A bet accepted after settlement-service has seen its match finish SHALL be settled as soon as its `bet.accepted` event is consumed, using the stored match result.

#### Scenario: bet.accepted arrives after FINISHED
- **GIVEN** a `FINISHED` event for match M with result `X` was consumed
- **WHEN** a `bet.accepted` event for bet B on M with selection `X` is consumed
- **THEN** B is settled `WON` and one `bet.settled` message for B is published

#### Scenario: Concurrent finish and acceptance
- **WHEN** a `FINISHED` event for M and a `bet.accepted` event for a bet B on M are consumed at the same time
- **THEN** B is settled exactly once

### Requirement: Settlement announced on bet.settled
For each settled bet, settlement-service SHALL publish one `bet.settled` message keyed by the bet id, carrying the bet's user, match, outcome and payout. The settlement and the record of its announcement SHALL be stored in the same database transaction, so either both exist or neither does.

#### Scenario: Settlement published
- **WHEN** bet B on match M is settled `WON` with payout 105.00
- **THEN** within 10 seconds a `bet.settled` message keyed by B's id appears, carrying B's user, match M, outcome `WON` and payout 105.00

#### Scenario: Storing the announcement fails
- **WHEN** storing the `bet.settled` record for a bet fails while a `FINISHED` event is consumed
- **THEN** no settlement of that match is stored, and the event is processed again later

### Requirement: Settlement data in settlement-service's own database
The accepted bet projection, the settlements and settlement-service's outbox SHALL live only in `settlement_db`, which only settlement-service uses. The schema SHALL be created by settlement-service's own migrations.

#### Scenario: Schema created by settlement-service
- **WHEN** settlement-service starts against an empty `settlement_db`
- **THEN** its migrations create the accepted bet projection, the settlements and the outbox
