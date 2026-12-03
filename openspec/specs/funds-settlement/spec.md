# funds-settlement Specification

## Purpose

Defines wallet-service's side of settlement. It consumes `bet.settled` to pay out winnings and to consume the reserved stake of lost bets, exactly once per bet, with a ledger entry for every change.

## Requirements

### Requirement: Winning bet paid out
When wallet-service consumes a `bet.settled` event with outcome `WON` for a bet whose stake it reserved, it SHALL, in one database transaction:
- subtract the reserved stake from `reserved`;
- add the payout to `available`;
- record one `PAYOUT` ledger entry of the payout amount with the bet id.

#### Scenario: Bet won
- **GIVEN** user U's wallet has available 70.00 and reserved 30.00, and bet B's stake of 30.00 is reserved
- **WHEN** a `bet.settled` event for B with outcome `WON` and payout 63.00 is consumed
- **THEN** `GET /wallets/U` returns available 133.00 and reserved 0.00, and the ledger has one `PAYOUT` entry of 63.00 for B

### Requirement: Losing bet's stake consumed
When wallet-service consumes a `bet.settled` event with outcome `LOST` for a bet whose stake it reserved, it SHALL, in one database transaction:
- subtract the reserved stake from `reserved`, leaving `available` unchanged;
- record one `SETTLEMENT_LOSS` ledger entry of the stake amount with the bet id.

#### Scenario: Bet lost
- **GIVEN** user U's wallet has available 70.00 and reserved 30.00, and bet B's stake of 30.00 is reserved
- **WHEN** a `bet.settled` event for B with outcome `LOST` is consumed
- **THEN** `GET /wallets/U` returns available 70.00 and reserved 0.00, and the ledger has one `SETTLEMENT_LOSS` entry of 30.00 for B

### Requirement: Stake taken from the bet's reservation
The stake released on settlement SHALL be the amount wallet-service itself reserved for that bet, not a value taken from the event. Other reservations of the same wallet SHALL stay reserved.

#### Scenario: Two open bets, one settled
- **GIVEN** user U has reserved 30.00 for bet A and 20.00 for bet B (reserved 50.00)
- **WHEN** a `bet.settled` event for A with outcome `LOST` is consumed
- **THEN** U's reserved balance is 20.00

### Requirement: Each bet settled once in the wallet
A bet SHALL be settled in the wallet at most once, however often its `bet.settled` event is delivered. A repeated event whose `eventId` was already processed SHALL change nothing. The database SHALL refuse a second settlement entry for the same bet, independently of the application's own checks.

#### Scenario: Duplicate bet.settled
- **GIVEN** bet B was paid out
- **WHEN** the same `bet.settled` event for B is consumed again
- **THEN** balances and ledger are unchanged

#### Scenario: Duplicate BetSettledEvent does not double the payout
- **GIVEN** user U has available 0.00 and reserved 30.00 for bet B
- **WHEN** one `bet.settled` event for B with outcome `WON` and payout 60.00 is published twice with the same `eventId`
- **THEN** U ends with available 60.00 and reserved 0.00, the ledger has one `PAYOUT` entry for B, and `processed_events` holds the `eventId` once

#### Scenario: Second settlement entry refused by the database
- **GIVEN** bet B already has a `PAYOUT` entry
- **WHEN** a second `PAYOUT` or `SETTLEMENT_LOSS` entry for B is inserted directly
- **THEN** the database refuses it

### Requirement: Settlement without reservation refused
A `bet.settled` event for a bet whose stake wallet-service never reserved SHALL change nothing. It SHALL be published to `bet.settled.DLT` without retries and skipped, without blocking later events.

#### Scenario: Unknown bet
- **WHEN** a `bet.settled` event for a bet without a `RESERVE` ledger entry is consumed
- **THEN** no wallet changes, no ledger entry is written, the message is on `bet.settled.DLT`, and later `bet.settled` events are still processed

### Requirement: Concurrent settlement and other wallet changes
A settlement that runs concurrently with another change of the same wallet (a deposit, a reservation or another settlement) SHALL never overwrite that change. A settlement that loses the conflict SHALL be retried by wallet-service against the current balances, a bounded number of times with growing pauses.

#### Scenario: Settlement during a deposit
- **GIVEN** user U has available 0.00 and reserved 30.00 for bet B
- **WHEN** a `bet.settled` event for B with outcome `WON` and payout 60.00 is consumed while a deposit of 10 for U succeeds
- **THEN** U ends with available 70.00 and reserved 0.00
