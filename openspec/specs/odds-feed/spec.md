# odds-feed Specification

## Purpose

Defines the odds-feed service, a simulated sports data provider: it keeps sample matches running through their lifecycle, generates changing 1X2 odds with a per-match version, and publishes both to Kafka for the rest of BetStream.

## Requirements

### Requirement: Continuous supply of matches
odds-feed SHALL keep a configurable number of matches (default 5) that have not finished. When a match finishes, it SHALL create a new one, so the feed never runs dry. Each match SHALL have a new UUID, a home team, an away team and a kickoff time.

#### Scenario: Startup
- **WHEN** odds-feed starts with the default settings
- **THEN** it creates 5 matches and publishes a `CREATED` event for each

#### Scenario: Replacement after a match ends
- **WHEN** one of the running matches finishes
- **THEN** a new match is created and its `CREATED` event is published

### Requirement: Match lifecycle
Each match SHALL go through `CREATED` → `STARTED` → `FINISHED` in that order. `STARTED` follows after a configurable pre-match delay and `FINISHED` after a configurable match duration. A `match.events` event is published for each transition. The result SHALL be chosen at random from `1`, `X` and `2`.

#### Scenario: Full lifecycle
- **WHEN** a match is observed from creation until it finishes
- **THEN** exactly one `CREATED`, one `STARTED` and one `FINISHED` event are published for it, in that order

#### Scenario: Result
- **WHEN** a match finishes
- **THEN** its `FINISHED` event carries a result of `1`, `X` or `2`

#### Scenario: All results occur
- **WHEN** many matches are simulated
- **THEN** each of the results `1`, `X` and `2` occurs at least once

### Requirement: Live odds
While a match is `CREATED` or `STARTED`, odds-feed SHALL publish an `odds.updated` event for market `1X2` right after creation and then at a configurable interval (default 3 seconds). Every price SHALL be at least 1.01. After `FINISHED`, no more odds SHALL be published for that match.

#### Scenario: Odds keep changing
- **WHEN** a match is running and several intervals pass
- **THEN** several `odds.updated` events are published for it, and the prices are not all identical

#### Scenario: No odds after the end
- **WHEN** a match has finished
- **THEN** no further `odds.updated` event is published for that match

#### Scenario: Plausible prices
- **WHEN** any odds update is generated
- **THEN** all three prices are at least 1.01 and the implied probabilities (sum of 1/price) are between 1.0 and 1.15

### Requirement: Strictly increasing odds version
The `version` of a match's odds SHALL start at 1 and increase by exactly 1 with every published update of that match. Versions of different matches SHALL be independent.

#### Scenario: Version sequence
- **WHEN** a match receives its first four odds updates
- **THEN** they carry versions 1, 2, 3 and 4

#### Scenario: Independent matches
- **WHEN** two matches each receive updates
- **THEN** each match's versions start at 1 and increase on their own

### Requirement: Ordered publishing per match
All events of a match SHALL be published to their topics with the `matchId` as key, in the order they were generated. The `CREATED` event SHALL be published before the match's first odds update, and no odds update after its `FINISHED` event.

#### Scenario: Partition order
- **WHEN** a consumer reads all events of one match from `match.events` and `odds.updated`
- **THEN** `CREATED` comes first, odds versions appear in increasing order, and `FINISHED` comes last on `match.events`

### Requirement: Topics provisioned by the producer
On startup odds-feed SHALL create the topics `match.events` and `odds.updated` with 3 partitions each if they do not exist, and SHALL leave existing topics unchanged.

#### Scenario: Fresh broker
- **GIVEN** a broker on which neither topic exists and automatic topic creation is disabled
- **WHEN** odds-feed starts
- **THEN** both topics exist with 3 partitions and events are published to them

#### Scenario: Topics already exist
- **WHEN** odds-feed starts and both topics already exist
- **THEN** it starts normally and does not change them

### Requirement: Broker outages do not stop the simulation
When Kafka is unavailable, odds-feed SHALL keep simulating, log every event it fails to publish with its `matchId` and type, and continue publishing once Kafka is reachable again.

#### Scenario: Kafka comes back
- **GIVEN** odds-feed is running and Kafka is stopped
- **WHEN** Kafka is started again
- **THEN** odds-feed publishes new events without being restarted

### Requirement: Configurable timing
The number of matches, pre-match delay, match duration and odds interval SHALL be configurable without code changes. The defaults SHALL let a full match lifecycle be observed within a few minutes.

#### Scenario: Fast demo settings
- **GIVEN** odds-feed is configured with a 5-second pre-match delay, a 20-second match duration and a 1-second odds interval
- **WHEN** it runs for 30 seconds
- **THEN** at least one match has gone from `CREATED` to `FINISHED`
