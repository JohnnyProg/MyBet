# Spec Delta

## MODIFIED Requirements

### Requirement: Pending outbox records are published
bet-service, wallet-service and settlement-service SHALL each publish every pending record of their own outbox periodically. The interval SHALL be configurable, with a default of 500 ms. Each record SHALL go to the topic stored in it, with its message key and payload unchanged. The record SHALL then be marked as sent, with the time of sending.

#### Scenario: Bet placed reaches Kafka
- **WHEN** a bet is accepted through `POST /bets`
- **THEN** within 10 seconds a message appears on `bet.placed` whose key is the `betId` and whose payload is a valid `BetPlacedEvent` for that bet, and its outbox record is marked sent

#### Scenario: Bet accepted reaches Kafka
- **WHEN** bet-service changes a bet to `ACCEPTED`
- **THEN** within 10 seconds a message appears on `bet.accepted` whose key is the bet's `matchId` and whose payload is a valid `BetAcceptedEvent` for that bet, and its outbox record is marked sent

#### Scenario: Funds outcome reaches Kafka
- **WHEN** wallet-service reserves or rejects the stake of a bet
- **THEN** within 10 seconds a message appears on `wallet.funds-reserved` or `wallet.funds-rejected` whose key is the `betId`, and wallet-service's outbox record is marked sent

#### Scenario: Settlement reaches Kafka
- **WHEN** settlement-service settles a bet
- **THEN** within 10 seconds a message appears on `bet.settled` whose key is the `betId` and whose payload is a valid `BetSettledEvent` for that bet, and settlement-service's outbox record is marked sent

### Requirement: Topic exists before publishing
Each producing service SHALL create the topics it publishes at startup if missing, with 3 partitions, and leave an existing topic unchanged:
- bet-service creates `bet.placed` and `bet.accepted`;
- wallet-service creates `wallet.funds-reserved` and `wallet.funds-rejected`;
- settlement-service creates `bet.settled`.

#### Scenario: Fresh broker
- **GIVEN** a broker with automatic topic creation disabled and none of these topics
- **WHEN** bet-service, wallet-service and settlement-service start
- **THEN** `bet.placed`, `bet.accepted`, `wallet.funds-reserved`, `wallet.funds-rejected` and `bet.settled` exist with 3 partitions each
