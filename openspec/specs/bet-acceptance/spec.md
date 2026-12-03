# bet-acceptance Specification

## Purpose

Defines bet-service's side of the bet placement saga: applying wallet-service's funds outcome to a pending bet, so it becomes accepted or rejected, and announcing accepted bets to downstream services.

## Requirements

### Requirement: Bet accepted when funds are reserved
When bet-service receives a `wallet.funds-reserved` event for a `PENDING` bet, it SHALL change the bet's status to `ACCEPTED` and record a `bet.accepted` event for it in the same database transaction.

#### Scenario: Funds reserved
- **GIVEN** bet B is `PENDING`
- **WHEN** a `wallet.funds-reserved` event for B is consumed
- **THEN** `GET /bets/B` returns status `ACCEPTED`, and within 10 seconds a `bet.accepted` message for B appears, keyed by B's `matchId`, carrying B's user, match, selection, stake and odds

### Requirement: Bet rejected when funds are rejected
When bet-service receives a `wallet.funds-rejected` event for a `PENDING` bet, it SHALL change the bet's status to `REJECTED`, keep the event's reason as the bet's rejection reason, and SHALL NOT record a `bet.accepted` event.

#### Scenario: Insufficient funds
- **GIVEN** bet B is `PENDING`
- **WHEN** a `wallet.funds-rejected` event for B with reason `INSUFFICIENT_FUNDS` is consumed
- **THEN** `GET /bets/B` returns status `REJECTED` with rejection reason `INSUFFICIENT_FUNDS`, and no `bet.accepted` message for B is published

### Requirement: Status and event are atomic
A bet's change to `ACCEPTED` and its `bet.accepted` record SHALL be stored together or not at all. If storing fails, the wallet event SHALL be processed again later.

#### Scenario: Storing bet.accepted fails
- **GIVEN** bet B is `PENDING`
- **WHEN** storing the `bet.accepted` record for B fails while a `wallet.funds-reserved` event for B is consumed
- **THEN** B is still `PENDING` and the event is processed again

### Requirement: Decisions are final and repeat-safe
Only a `PENDING` bet SHALL change status. A repeated outcome (an event whose `eventId` was already processed, or an outcome that matches the bet's current status) SHALL change nothing, SHALL NOT record another `bet.accepted` and SHALL notify no live client. An outcome contradicting an already decided bet SHALL be logged and ignored.

#### Scenario: Duplicate funds-reserved
- **GIVEN** bet B is `ACCEPTED` and one `bet.accepted` record exists for it
- **WHEN** the same `wallet.funds-reserved` event for B is consumed again
- **THEN** B stays `ACCEPTED` and there is still one `bet.accepted` record for B

#### Scenario: Contradicting outcome
- **GIVEN** bet B is `REJECTED`
- **WHEN** a `wallet.funds-reserved` event for B is consumed
- **THEN** B stays `REJECTED`, no `bet.accepted` record is written, and a warning naming B is logged

### Requirement: Unknown or unreadable wallet events are skipped
A wallet outcome for a bet id that bet-service does not know, or a message whose payload cannot be read or violates the contract, SHALL be published to `<topic>.DLT` without retries and skipped, without changing any bet; later messages SHALL still be processed.

#### Scenario: Unknown bet
- **WHEN** a `wallet.funds-reserved` event for a bet id that does not exist is consumed
- **THEN** no bet changes, the message is published to `wallet.funds-reserved.DLT`, and the next message is processed

#### Scenario: Malformed payload
- **WHEN** a message `not-json` arrives on `wallet.funds-rejected`
- **THEN** it is published to `wallet.funds-rejected.DLT` and later messages are processed
