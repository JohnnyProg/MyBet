# funds-reservation Specification

## Purpose

Defines wallet-service's side of the bet placement saga: for every placed bet it either reserves the stake in the user's wallet or rejects the bet, and reports the outcome to bet-service through Kafka without ever losing or double-spending money.

## Requirements

### Requirement: Stake reserved when funds suffice
When wallet-service receives a `bet.placed` event and the user's wallet has `available` greater than or equal to the stake, it SHALL move the stake from `available` to `reserved`, record one `RESERVE` ledger entry with the bet id and the stake, and record a `wallet.funds-reserved` event for the bet, all in one database transaction.

#### Scenario: Enough funds
- **GIVEN** user U's wallet has available 100.00 and reserved 0.00
- **WHEN** a `bet.placed` event for bet B of U with stake 30 is consumed
- **THEN** the wallet has available 70.00 and reserved 30.00, the ledger has one `RESERVE` entry of 30.00 for B, and within 10 seconds a `wallet.funds-reserved` message for B with amount 30.00 appears, keyed by B's id

#### Scenario: Exactly enough funds
- **GIVEN** user U's wallet has available 30.00
- **WHEN** a `bet.placed` event for U with stake 30 is consumed
- **THEN** the stake is reserved and available becomes 0.00

### Requirement: Bet rejected when funds are insufficient
When the user's wallet has `available` lower than the stake, wallet-service SHALL record a `wallet.funds-rejected` event for the bet with reason `INSUFFICIENT_FUNDS` and SHALL NOT change the wallet or the ledger.

#### Scenario: Not enough funds
- **GIVEN** user U's wallet has available 20.00
- **WHEN** a `bet.placed` event for bet B of U with stake 30 is consumed
- **THEN** within 10 seconds a `wallet.funds-rejected` message for B with reason `INSUFFICIENT_FUNDS` appears, keyed by B's id, and the wallet still has available 20.00 and no `RESERVE` entry for B

### Requirement: Bet rejected when the user has no wallet
When the user has no wallet, wallet-service SHALL record a `wallet.funds-rejected` event for the bet with reason `WALLET_NOT_FOUND` and SHALL NOT create a wallet.

#### Scenario: User never deposited
- **GIVEN** user U has no wallet
- **WHEN** a `bet.placed` event for bet B of U is consumed
- **THEN** a `wallet.funds-rejected` message for B with reason `WALLET_NOT_FOUND` appears, and `GET /wallets/U` still answers 404

### Requirement: Outcome and balance change are atomic
The balance change, the ledger entry and the outcome event of one bet SHALL be stored together or not at all. If storing fails, the `bet.placed` event SHALL be processed again later.

#### Scenario: Storing the outcome fails
- **GIVEN** user U's wallet has available 100.00
- **WHEN** storing the `wallet.funds-reserved` record for a bet of U with stake 30 fails
- **THEN** the wallet still has available 100.00, there is no `RESERVE` entry for the bet, and the event is processed again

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
