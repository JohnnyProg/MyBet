# bet-history Specification

## Purpose

Defines how clients read placed bets from bet-service: a single bet by id, to follow its status after placement, and the list of a user's bets.

## Requirements

### Requirement: Get a bet
`GET /bets/{id}` SHALL return HTTP 200 with JSON `id`, `userId`, `matchId`, `selection`, `stake`, `odds`, `status` and `createdAt`. Stake and odds SHALL be JSON numbers with 2 decimal places. `status` SHALL be `PENDING`, `ACCEPTED` or `REJECTED`; a `REJECTED` bet SHALL also carry `rejectionReason` (`INSUFFICIENT_FUNDS` or `WALLET_NOT_FOUND`), which SHALL be absent for other statuses.

#### Scenario: Existing bet
- **GIVEN** a placed bet with stake 50 on selection `1` at 2.10
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response is HTTP 200 with stake 50.00, odds 2.10, selection `1` and status `PENDING`, without `rejectionReason`

#### Scenario: Accepted bet
- **GIVEN** a bet whose stake the wallet reserved
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response has status `ACCEPTED` and no `rejectionReason`

#### Scenario: Rejected bet
- **GIVEN** a bet the wallet rejected for insufficient funds
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response has status `REJECTED` and `rejectionReason` `INSUFFICIENT_FUNDS`

### Requirement: Bet not found and invalid ids
`GET /bets/{id}` SHALL return HTTP 404 with a problem-details body when no bet has that id, and HTTP 400 with a problem-details body when `{id}` is not a UUID.

#### Scenario: Unknown bet
- **WHEN** a client requests a UUID that is not a bet
- **THEN** the response is HTTP 404 with `Content-Type: application/problem+json`

#### Scenario: Malformed id
- **WHEN** a client calls `GET /bets/not-a-uuid`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json`

### Requirement: List a user's bets
`GET /users/{id}/bets` SHALL return HTTP 200 with a JSON array of that user's bets, in the same shape as `GET /bets/{id}`, newest first (by creation time, then by id), whatever their status. A user without bets SHALL get `[]`. A non-UUID `{id}` SHALL get HTTP 400 with a problem-details body.

#### Scenario: Two bets
- **GIVEN** user U placed bet A and later bet B, and user V placed bet C
- **WHEN** a client calls `GET /users/U/bets`
- **THEN** the response contains exactly B then A

#### Scenario: Mixed statuses
- **GIVEN** user U has one `ACCEPTED` and one `REJECTED` bet
- **WHEN** a client calls `GET /users/U/bets`
- **THEN** both are listed with their statuses, and only the rejected one carries `rejectionReason`

#### Scenario: No bets
- **WHEN** a client calls `GET /users/{id}/bets` for a user without bets
- **THEN** the response is HTTP 200 with `[]`

### Requirement: Documented read API
The OpenAPI description at `/v3/api-docs` SHALL include `GET /bets/{id}` and `GET /users/{id}/bets` with their response schemas and the 400 and 404 responses.

#### Scenario: Endpoints documented
- **WHEN** a client fetches `/v3/api-docs`
- **THEN** it contains `GET /bets/{id}` including its 404 response and `GET /users/{id}/bets`
