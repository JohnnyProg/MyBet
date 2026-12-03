## MODIFIED Requirements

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
