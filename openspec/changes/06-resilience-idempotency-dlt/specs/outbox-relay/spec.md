## ADDED Requirements

### Requirement: Broker outage does not lose events
While Kafka is unreachable, business writes that emit events (e.g. placing a bet) SHALL still succeed and their outbox records SHALL stay pending. Once Kafka is reachable again, every pending record SHALL be published without restarting the service.

#### Scenario: Bet placed during a Kafka outage
- **GIVEN** Kafka is unreachable
- **WHEN** a bet is posted
- **THEN** the response is HTTP 202, the bet is stored `PENDING` and its outbox record stays pending

#### Scenario: Kafka recovers
- **GIVEN** a bet was placed while Kafka was unreachable
- **WHEN** Kafka is reachable again
- **THEN** within 30 seconds its `bet.placed` message appears on Kafka and the outbox record is marked sent
