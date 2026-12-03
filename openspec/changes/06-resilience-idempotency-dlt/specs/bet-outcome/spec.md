## MODIFIED Requirements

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
