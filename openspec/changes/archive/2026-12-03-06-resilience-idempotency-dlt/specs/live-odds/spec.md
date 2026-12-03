## MODIFIED Requirements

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

### Requirement: Latest odds cached per match
bet-service SHALL consume `odds.updated` and keep, in Redis under key `odds:{matchId}`, the latest accepted odds for each match: market, the prices of `1`, `X` and `2`, version, and the event's `occurredAt`. Each applied event SHALL be recorded in `processed_events` of `bet_db`; when the odds cannot be written to Redis the record SHALL NOT be kept, so the event is retried.

#### Scenario: First update
- **WHEN** an `odds.updated` event with version 1 is consumed for a match without cached odds
- **THEN** `odds:{matchId}` holds that event's market, prices, version 1 and timestamp

#### Scenario: Odds before the match is known
- **WHEN** odds arrive for a match that is not in the match catalog
- **THEN** the odds are cached anyway
