## MODIFIED Requirements

### Requirement: Faulty events do not block the topic
An event that cannot be read SHALL be published to `match.events.DLT` at once; an event that cannot be applied SHALL be published there after the configured retries. Later events SHALL be processed normally.

#### Scenario: Malformed payload
- **WHEN** a message that is not a valid `MatchEvent` is published to `match.events`, followed by a valid one
- **THEN** the faulty message is published to `match.events.DLT`, and the valid event is applied
