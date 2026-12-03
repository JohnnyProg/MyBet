# bet-placement Specification

## Purpose

Defines how a user places a bet through bet-service's `POST /bets`: who the user is, what a valid request is, how rate limiting and HTTP idempotency protect against floods and duplicates, when a bet is refused because the match or the odds changed, and how a bet and its `bet.placed` event are stored together.

## Requirements

### Requirement: Place a bet
`POST /bets` with headers `X-User-Id` and `Idempotency-Key` and JSON body `matchId`, `selection`, `stake`, `expectedOdds` SHALL, when every check passes, store a new bet with status `PENDING` at the cached odds and return HTTP 202 with JSON `betId` and `status` `PENDING` and a `Location` header `/bets/{betId}`.

#### Scenario: Bet accepted for processing
- **GIVEN** a `STARTED` match with cached odds `1`: 2.10 and no earlier bets by user U
- **WHEN** user U posts `{matchId, selection: "1", stake: 50, expectedOdds: 2.10}` with a new idempotency key
- **THEN** the response is HTTP 202 with a `betId` and status `PENDING`, and `GET /bets/{betId}` returns that bet with stake 50.00 and odds 2.10

#### Scenario: Equal odds written differently
- **GIVEN** cached odds `1`: 2.10
- **WHEN** a bet on `1` is posted with `expectedOdds` 2.1
- **THEN** the response is HTTP 202

### Requirement: User identification
The user SHALL be identified by the `X-User-Id` header, a UUID. Requests to `POST /bets` without it, or with a value that is not a UUID, SHALL be rejected with HTTP 400 and a problem-details body, and SHALL NOT create a bet.

#### Scenario: Missing user header
- **WHEN** `POST /bets` is sent without `X-User-Id`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json` and no bet is stored

#### Scenario: Malformed user header
- **WHEN** `POST /bets` is sent with `X-User-Id: alice`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json`

### Requirement: Request validation
`POST /bets` SHALL reject with HTTP 400 and a problem-details body naming the invalid field: a missing or non-UUID `matchId`; a `selection` other than `1`, `X` or `2`; a `stake` that is missing, not greater than 0 or has more than 2 decimal places; an `expectedOdds` that is missing or below 1.01; a missing or blank `Idempotency-Key`, or one longer than 100 characters.

#### Scenario: Invalid selection
- **WHEN** a bet is posted with selection `3`
- **THEN** the response is HTTP 400 naming `selection`, and no bet is stored

#### Scenario: Non-positive stake
- **WHEN** a bet is posted with stake 0
- **THEN** the response is HTTP 400 naming `stake`

#### Scenario: Stake with fractions of a cent
- **WHEN** a bet is posted with stake 10.005
- **THEN** the response is HTTP 400 naming `stake`

#### Scenario: Missing idempotency key
- **WHEN** a valid bet is posted without `Idempotency-Key`
- **THEN** the response is HTTP 400 naming `Idempotency-Key`, and no bet is stored

### Requirement: Rate limit per user
bet-service SHALL accept at most N `POST /bets` requests per user per second (N configurable, default 5), counted in Redis so the limit holds across instances. Further requests in the same second SHALL get HTTP 429 with a `Retry-After` header and a problem-details body, and SHALL NOT create a bet. Other users SHALL NOT be affected.

#### Scenario: Over the limit
- **GIVEN** a limit of 5 per second
- **WHEN** user U sends 6 valid bets with different idempotency keys within one second
- **THEN** 5 responses are HTTP 202, one is HTTP 429 with `Retry-After`, and exactly 5 bets are stored for U

#### Scenario: Limit is per user
- **GIVEN** user U has exhausted the limit in the current second
- **WHEN** user V posts a valid bet in the same second
- **THEN** V's response is HTTP 202

#### Scenario: Next second
- **GIVEN** user U received HTTP 429
- **WHEN** U posts again after the `Retry-After` interval
- **THEN** the request is processed normally

### Requirement: Idempotent bet placement
A request repeating an `Idempotency-Key` whose earlier request returned HTTP 202 SHALL return the same status, `betId` and body as the original and SHALL NOT store another bet or outbox record. Keys SHALL be remembered for at least 24 hours.

#### Scenario: Double click
- **WHEN** the same valid bet is posted twice with the same `Idempotency-Key`
- **THEN** both responses are HTTP 202 with the same `betId`, and exactly one bet and one `bet.placed` outbox record exist

#### Scenario: Retry after odds changed
- **GIVEN** a bet was accepted with key K at odds 2.10 and the odds then changed to 2.30
- **WHEN** the same request with key K is sent again
- **THEN** the response is the original HTTP 202 with the original `betId`, not HTTP 409

### Requirement: Concurrent duplicates
While a request with a given `Idempotency-Key` is being processed, another request with the same key SHALL be rejected with HTTP 409 and a problem-details body stating that the request is in progress, and SHALL NOT store a bet.

#### Scenario: Two simultaneous requests
- **WHEN** 10 identical bets with the same `Idempotency-Key` are posted concurrently
- **THEN** exactly one bet is stored, and every response is either HTTP 202 with that bet's `betId` or HTTP 409 "in progress"

### Requirement: Reused key with a different request
An `Idempotency-Key` SHALL be bound to the user and request body it was first used with. Reusing it with a different user or body SHALL return HTTP 422 with a problem-details body and SHALL NOT store a bet.

#### Scenario: Same key, different stake
- **GIVEN** a bet with stake 50 was accepted with key K
- **WHEN** user U posts a bet with stake 60 and key K
- **THEN** the response is HTTP 422 and no second bet is stored

### Requirement: Refused requests can be retried with the same key
A request rejected for validation, odds or match reasons (HTTP 400, 404, 409 other than "in progress", 422) or failing with HTTP 5xx SHALL NOT bind its `Idempotency-Key`; a later request with that key SHALL be evaluated afresh.

#### Scenario: Retry after an odds conflict
- **GIVEN** a bet posted with key K was refused with HTTP 409 because the odds changed to 2.30
- **WHEN** the client posts the bet again with key K and `expectedOdds` 2.30
- **THEN** the response is HTTP 202

### Requirement: Bets only on open matches
A bet SHALL be refused when its match is not in the match catalog (HTTP 404) or is `FINISHED` (HTTP 409). Matches with status `CREATED` or `STARTED` SHALL accept bets. Refusals SHALL use problem-details bodies and SHALL NOT store a bet.

#### Scenario: Finished match
- **GIVEN** a match with status `FINISHED`
- **WHEN** a bet on it is posted
- **THEN** the response is HTTP 409 with `Content-Type: application/problem+json` stating that the match is finished, and no bet is stored

#### Scenario: Unknown match
- **WHEN** a bet is posted for a `matchId` not in the catalog
- **THEN** the response is HTTP 404 with a problem-details body

### Requirement: Bets only at the current odds
A bet SHALL be refused with HTTP 409 when the cached price of its selection differs numerically from `expectedOdds`. The problem-details body SHALL contain the current prices of `1`, `X` and `2` and the odds `version`, so the client can retry. When no odds are cached for the match the response SHALL be HTTP 409 without prices. No bet SHALL be stored.

#### Scenario: Odds changed
- **GIVEN** cached odds `1`: 2.30, `X`: 3.40, `2`: 3.00 at version 18
- **WHEN** a bet on `1` with `expectedOdds` 2.10 is posted
- **THEN** the response is HTTP 409 whose body contains `currentOdds` with 2.30 for `1` and `version` 18, and no bet is stored

#### Scenario: No odds yet
- **GIVEN** a `CREATED` match with no cached odds
- **WHEN** a bet on it is posted
- **THEN** the response is HTTP 409 and no bet is stored

### Requirement: Bet and event stored atomically
An accepted bet and its `bet.placed` outbox record SHALL be written in one database transaction in `bet_db`: either both exist or neither. The outbox record SHALL hold the complete `BetPlacedEvent` payload with the bet's id, user, match, selection, stake and odds.

#### Scenario: Both written
- **WHEN** a bet is accepted
- **THEN** `bets` contains it with status `PENDING` and `outbox` contains one pending `bet.placed` record whose key and payload `betId` equal the bet's id

#### Scenario: Outbox write fails
- **GIVEN** writing the outbox record fails
- **WHEN** a bet is posted
- **THEN** the response is HTTP 5xx and neither the bet nor an outbox record is stored

### Requirement: Bets stored in bet-service's own database
Bets SHALL be stored in table `bets` of `bet_db` with id, user, match, selection, stake, odds, status, creation time and a version for optimistic locking. The database SHALL enforce stake greater than 0, odds of at least 1.01, selection in `1`/`X`/`2`, and a known status. Tables SHALL be created by versioned migrations.

#### Scenario: Database rejects an invalid bet
- **WHEN** a row with stake 0 is inserted into `bets` directly
- **THEN** the insert fails with a constraint violation

### Requirement: Redis unavailable
When Redis cannot be reached, `POST /bets` SHALL refuse bets (fail closed) with HTTP 503, a `Retry-After` header and a problem-details body, without storing anything, rather than accept bets without rate limiting, idempotency or odds checks. The refusal SHALL come within a few seconds (a bounded Redis timeout), not after the request hangs. When Redis is reachable again, bets SHALL be accepted without restarting bet-service.

#### Scenario: Redis down
- **GIVEN** Redis is unreachable
- **WHEN** a valid bet is posted
- **THEN** the response is HTTP 503 with a `Retry-After` header within 5 seconds, and no bet and no outbox record is stored

#### Scenario: Redis back
- **GIVEN** Redis was unreachable and is reachable again
- **WHEN** a valid bet is posted
- **THEN** the response is HTTP 202

### Requirement: Documented placement API
The OpenAPI description at `/v3/api-docs` SHALL include `POST /bets` with its headers, request body schema, the 202 response and the 400, 404, 409, 422, 429 and 503 responses.

#### Scenario: Endpoint documented
- **WHEN** a client fetches `/v3/api-docs`
- **THEN** it contains `POST /bets` with the `Idempotency-Key` and `X-User-Id` headers and the 202, 409 and 429 responses
