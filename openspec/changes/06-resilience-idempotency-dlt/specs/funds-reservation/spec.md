## MODIFIED Requirements

### Requirement: Stake reserved at most once per bet
A bet's stake SHALL be reserved at most once, even when the same `bet.placed` event is delivered more than once. A repeated delivery of an event whose `eventId` was already processed, or of any event for a bet whose stake is already reserved, SHALL change nothing and SHALL NOT record another outcome event.

#### Scenario: Duplicate delivery after reservation
- **GIVEN** the stake 30 of bet B was reserved
- **WHEN** the same `bet.placed` event for B is consumed again
- **THEN** reserved is still 30.00, the ledger still has one `RESERVE` entry for B, and no second `wallet.funds-reserved` record is written

#### Scenario: Duplicate BetPlacedEvent delivered twice
- **GIVEN** user U's wallet has available 100.00
- **WHEN** one `bet.placed` event with stake 40 is published twice with the same `eventId`
- **THEN** U has available 60.00 and reserved 40.00, the ledger has one `RESERVE` entry for the bet, `processed_events` holds the `eventId` once, and exactly one funds outcome is published

### Requirement: No overdraft under concurrent bets
Bets of the same user processed at the same time SHALL never reserve more than the wallet's available balance in total, and `available` SHALL never be below 0. A reservation that loses an optimistic-lock conflict with another change of the same wallet SHALL be retried by wallet-service against the current balances, a bounded number of times with growing pauses, before the event is handed to the consumer's error handling.

#### Scenario: Two bets compete for the same funds
- **GIVEN** user U's wallet has available 100.00
- **WHEN** `bet.placed` events for two bets of U with stake 60 each are consumed
- **THEN** exactly one is reserved and the other is rejected with `INSUFFICIENT_FUNDS`, leaving available 40.00 and reserved 60.00

#### Scenario: Many parallel bets on one wallet
- **GIVEN** user U's wallet has available 100.00
- **WHEN** 10 bets of U with stake 30 each are processed concurrently
- **THEN** exactly 3 are reserved and 7 rejected with `INSUFFICIENT_FUNDS`, U ends with available 10.00 and reserved 90.00, and at no time is `available` below 0

### Requirement: Unprocessable events do not block the partition
A `bet.placed` message whose payload cannot be read or violates the contract SHALL be published to `bet.placed.DLT` without retries and skipped, without changing any wallet; later messages SHALL still be processed.

#### Scenario: Malformed payload
- **GIVEN** a message `not-json` followed by a valid `bet.placed` event on the same partition
- **WHEN** wallet-service consumes them
- **THEN** the first is published to `bet.placed.DLT` and the second is processed normally
