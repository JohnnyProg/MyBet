# live-odds Specification

## Purpose

Defines bet-service's live odds: the cache of the latest odds per match built from `odds.updated`, the protection against out-of-order and duplicate updates, and the endpoint that serves odds without touching the database.

## Requirements

### Requirement: Latest odds cached per match
bet-service SHALL consume `odds.updated` and keep, in Redis under key `odds:{matchId}`, the latest accepted odds for each match: market, the prices of `1`, `X` and `2`, version, and the event's `occurredAt`. Each applied event SHALL be recorded in `processed_events` of `bet_db`; when the odds cannot be written to Redis the record SHALL NOT be kept, so the event is retried.

#### Scenario: First update
- **WHEN** an `odds.updated` event with version 1 is consumed for a match without cached odds
- **THEN** `odds:{matchId}` holds that event's market, prices, version 1 and timestamp

#### Scenario: Odds before the match is known
- **WHEN** odds arrive for a match that is not in the match catalog
- **THEN** the odds are cached anyway

### Requirement: Out-of-order and duplicate updates are ignored
An odds update SHALL be applied only if its version is greater than the cached version for that match. An update with an equal or lower version SHALL leave the cached odds unchanged and SHALL be logged at debug level.

#### Scenario: Older update arrives late
- **GIVEN** cached odds with version 5
- **WHEN** an update with version 3 is consumed
- **THEN** the cached odds still have version 5 and the version-5 prices

#### Scenario: Duplicate update
- **GIVEN** cached odds with version 5
- **WHEN** another update with version 5 is consumed
- **THEN** the cached odds are unchanged

#### Scenario: Newer update
- **GIVEN** cached odds with version 5
- **WHEN** an update with version 6 is consumed
- **THEN** the cached odds have version 6 and the version-6 prices

### Requirement: Atomic version check
The comparison with the cached version and the write of the new odds SHALL happen as one atomic operation in the cache. Concurrent updates for the same match SHALL therefore never leave an older version in place of a newer one, nor mix prices of two versions.

#### Scenario: Concurrent writers
- **WHEN** updates with versions 1 to 50 for one match are written concurrently in random order
- **THEN** the cached odds have version 50 and exactly the prices of version 50

### Requirement: Get odds of a match
`GET /matches/{id}/odds` SHALL return HTTP 200 with JSON `matchId`, `market`, `odds` (`1`, `X`, `2`), `version` and `updatedAt`. Odds come only from the cache: the request SHALL NOT query the database, and there is no database fallback. When Redis cannot be reached, the request SHALL be answered within a few seconds with HTTP 503, a `Retry-After` header and a problem-details body.

#### Scenario: Odds available
- **GIVEN** cached odds with version 17 and prices 2.10 / 3.40 / 3.00 for a match
- **WHEN** a client calls `GET /matches/{id}/odds` for that match
- **THEN** the response is HTTP 200 with version 17 and those prices

#### Scenario: Database unavailable
- **GIVEN** cached odds for a match and the database unreachable
- **WHEN** a client calls `GET /matches/{id}/odds`
- **THEN** the response is still HTTP 200 with the cached odds

#### Scenario: Redis unavailable
- **GIVEN** Redis is unreachable
- **WHEN** a client calls `GET /matches/{id}/odds`
- **THEN** the response is HTTP 503 with a `Retry-After` header within 5 seconds

### Requirement: Odds not found and invalid ids
When no odds are cached for the requested match, `GET /matches/{id}/odds` SHALL return HTTP 404 with a problem-details JSON body. When `{id}` is not a UUID, it SHALL return HTTP 400 with a problem-details JSON body.

#### Scenario: Unknown match
- **WHEN** a client requests odds for a UUID that has no cached odds
- **THEN** the response is HTTP 404 with `Content-Type: application/problem+json`

#### Scenario: Malformed id
- **WHEN** a client calls `GET /matches/not-a-uuid/odds`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json`

### Requirement: End-to-end odds flow
An `odds.updated` event published to Kafka SHALL become visible through `GET /matches/{id}/odds` without any further action.

#### Scenario: From Kafka to the API
- **GIVEN** bet-service is running against Kafka, PostgreSQL and Redis
- **WHEN** an `odds.updated` event with version 3 is published for a match, followed by one with version 2
- **THEN** within 10 seconds `GET /matches/{id}/odds` returns version 3, and it still returns version 3 after the version-2 event has been consumed
