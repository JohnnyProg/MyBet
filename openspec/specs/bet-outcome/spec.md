# bet-outcome Specification

## Purpose

Defines bet-service's side of settlement. It consumes `bet.settled` so that an accepted bet becomes `WON` or `LOST` with its payout, and the change is announced to live clients.

## Requirements

### Requirement: Settled bet marked won or lost
When bet-service consumes a `bet.settled` event for an `ACCEPTED` bet, it SHALL change the bet's status to the event's outcome (`WON` or `LOST`) and store the event's payout with the bet.

#### Scenario: Bet won
- **GIVEN** bet B is `ACCEPTED`
- **WHEN** a `bet.settled` event for B with outcome `WON` and payout 105.00 is consumed
- **THEN** `GET /bets/B` returns status `WON` and payout 105.00

#### Scenario: Bet lost
- **GIVEN** bet B is `ACCEPTED`
- **WHEN** a `bet.settled` event for B with outcome `LOST` is consumed
- **THEN** `GET /bets/B` returns status `LOST` and payout 0.00

### Requirement: Only accepted bets are settled
A settled bet SHALL never change again. A repeated `bet.settled` event (by `eventId` or by the bet's current outcome) SHALL be a no-op. An event with a contradicting outcome for a settled bet, or any `bet.settled` event for a `PENDING` or `REJECTED` bet, SHALL be logged and SHALL change nothing. An event for a bet id bet-service does not know SHALL be published to `bet.settled.DLT` without retries.

#### Scenario: Duplicate bet.settled
- **GIVEN** bet B is `WON`
- **WHEN** the same `bet.settled` event for B is consumed again
- **THEN** B stays `WON` with the same payout

#### Scenario: Settlement of a rejected bet
- **GIVEN** bet B is `REJECTED`
- **WHEN** a `bet.settled` event for B is consumed
- **THEN** B stays `REJECTED`

#### Scenario: Unknown bet
- **WHEN** a `bet.settled` event for a bet id bet-service does not know is consumed
- **THEN** it is published to `bet.settled.DLT`, and later events are still processed

### Requirement: Settlement announced to live clients
After a bet's change to `WON` or `LOST` is committed, clients of `GET /bets/stream` interested in that bet SHALL receive a `bet-status` event with the new status and payout. A repeated or ignored `bet.settled` event SHALL produce no stream event.

#### Scenario: Win seen live
- **GIVEN** a client is connected to `GET /bets/stream?userId=U`, and U's bet B is `ACCEPTED`
- **WHEN** a `bet.settled` event for B with outcome `WON` is consumed
- **THEN** the client receives a `bet-status` event for B with status `WON` and its payout

#### Scenario: No event for a duplicate
- **GIVEN** a client is connected and bet B is already `WON`
- **WHEN** the same `bet.settled` event for B is consumed again
- **THEN** the client receives no new event for B
