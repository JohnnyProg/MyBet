# match-catalog Specification

## Purpose

Defines bet-service's catalog of matches: how it builds and stores match state from `match.events`, and how clients list matches through its REST API.

## Requirements

### Requirement: Match state built from match events
bet-service SHALL consume `match.events` and keep one stored record per `matchId` with teams, kickoff time, status and result, taken from the event's match snapshot. An event for a match it has not seen yet SHALL create the record, whatever the event type.

#### Scenario: New match
- **WHEN** a `CREATED` event for an unknown match is consumed
- **THEN** a match with that id, those teams and kickoff time and status `CREATED` is stored

#### Scenario: Match finishes
- **GIVEN** a stored match with status `STARTED`
- **WHEN** its `FINISHED` event with result `2` is consumed
- **THEN** the stored match has status `FINISHED` and result `2`

#### Scenario: First event seen is not CREATED
- **WHEN** a `STARTED` event arrives for a match bet-service has never seen
- **THEN** the match is stored with status `STARTED` and the teams from the event

### Requirement: Match status only moves forward
A stored match's status SHALL only advance in the order `CREATED` → `STARTED` → `FINISHED`. An event that would keep or move the status backwards SHALL be ignored, so replayed and duplicate events leave the stored state unchanged. A `FINISHED` match's result SHALL never change.

#### Scenario: Duplicate event
- **GIVEN** a stored match with status `FINISHED` and result `1`
- **WHEN** the same `FINISHED` event is consumed again
- **THEN** the stored match is unchanged

#### Scenario: Stale event
- **GIVEN** a stored match with status `FINISHED`
- **WHEN** a `STARTED` event for it is consumed
- **THEN** the stored match keeps status `FINISHED`

### Requirement: Matches stored in bet-service's own database
Match state SHALL be stored in the `matches` table of `bet_db`, which only bet-service accesses. The table structure SHALL be created and evolved by versioned migrations that run automatically when bet-service starts.

#### Scenario: Empty database
- **GIVEN** an empty `bet_db`
- **WHEN** bet-service starts
- **THEN** the `matches` table exists and the applied migration version is recorded

### Requirement: Catalog includes matches created before bet-service started
On its first start, bet-service SHALL read `match.events` from the earliest retained event. After that it SHALL continue from where it stopped.

#### Scenario: Late start
- **GIVEN** odds-feed has already published `CREATED` events
- **WHEN** bet-service starts for the first time
- **THEN** those matches appear in the catalog

### Requirement: Faulty events do not block the topic
An event that cannot be read SHALL be published to `match.events.DLT` at once; an event that cannot be applied SHALL be published there after the configured retries. Later events SHALL be processed normally.

#### Scenario: Malformed payload
- **WHEN** a message that is not a valid `MatchEvent` is published to `match.events`, followed by a valid one
- **THEN** the faulty message is published to `match.events.DLT`, and the valid event is applied

### Requirement: List matches
`GET /matches` SHALL return HTTP 200 with a JSON array of all stored matches. Each element has `id`, `homeTeam`, `awayTeam`, `kickoffAt`, `status` and `result` (`null` unless finished). Elements are ordered by `kickoffAt` ascending, then by `id`.

#### Scenario: Matches present
- **GIVEN** two stored matches with different kickoff times
- **WHEN** a client calls `GET /matches`
- **THEN** the response contains both, the earlier kickoff first

#### Scenario: No matches
- **WHEN** a client calls `GET /matches` and no match is stored
- **THEN** the response is HTTP 200 with `[]`

### Requirement: Documented API
bet-service SHALL publish an OpenAPI description of its REST endpoints at `/v3/api-docs` and an interactive Swagger UI at `/swagger-ui.html`. The description SHALL include every endpoint with its response schemas and error responses.

#### Scenario: Endpoints documented
- **WHEN** a client fetches `/v3/api-docs`
- **THEN** it contains `GET /matches` and `GET /matches/{id}/odds`, including the 404 response of the latter

#### Scenario: Swagger UI
- **WHEN** a developer opens `http://localhost:8082/swagger-ui.html`
- **THEN** the UI lists both endpoints and can call them
