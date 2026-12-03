# bet-history Specification

## Purpose

Defines how clients read placed bets from bet-service: a single bet by id, to follow its status after placement, and the list of a user's bets.

## Requirements

### Requirement: Get a bet
`GET /bets/{id}` SHALL return HTTP 200 with JSON `id`, `userId`, `matchId`, `selection`, `stake`, `odds`, `status` and `createdAt`. Stake and odds SHALL be JSON numbers with 2 decimal places. `status` SHALL be `PENDING`, `ACCEPTED`, `REJECTED`, `WON` or `LOST`. Two fields appear only for some statuses:
- a `REJECTED` bet SHALL also carry `rejectionReason` (`INSUFFICIENT_FUNDS` or `WALLET_NOT_FOUND`), which SHALL be absent for other statuses;
- a `WON` or `LOST` bet SHALL also carry `payout`, a JSON number with 2 decimal places, which SHALL be absent for other statuses.

#### Scenario: Existing bet
- **GIVEN** a placed bet with stake 50 on selection `1` at 2.10
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response is HTTP 200 with stake 50.00, odds 2.10, selection `1` and status `PENDING`, without `rejectionReason` or `payout`

#### Scenario: Accepted bet
- **GIVEN** a bet whose stake the wallet reserved
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response has status `ACCEPTED` and neither `rejectionReason` nor `payout`

#### Scenario: Rejected bet
- **GIVEN** a bet the wallet rejected for insufficient funds
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response has status `REJECTED` and `rejectionReason` `INSUFFICIENT_FUNDS`

#### Scenario: Won bet
- **GIVEN** a bet with stake 50.00 at 2.10 that won
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response has status `WON` and payout 105.00

#### Scenario: Lost bet
- **GIVEN** a bet that lost
- **WHEN** a client calls `GET /bets/{id}` for it
- **THEN** the response has status `LOST` and payout 0.00

### Requirement: Bet not found and invalid ids
`GET /bets/{id}` SHALL return HTTP 404 with a problem-details body when no bet has that id, and HTTP 400 with a problem-details body when `{id}` is not a UUID.

#### Scenario: Unknown bet
- **WHEN** a client requests a UUID that is not a bet
- **THEN** the response is HTTP 404 with `Content-Type: application/problem+json`

#### Scenario: Malformed id
- **WHEN** a client calls `GET /bets/not-a-uuid`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json`

### Requirement: List a user's bets
`GET /users/{id}/bets` SHALL return HTTP 200 with a JSON array of that user's bets. Each bet SHALL have the same shape as in `GET /bets/{id}`. Bets of every status SHALL be listed, newest first (by creation time, then by id). A user without bets SHALL get `[]`. A non-UUID `{id}` SHALL get HTTP 400 with a problem-details body.

#### Scenario: Two bets
- **GIVEN** user U placed bet A and later bet B, and user V placed bet C
- **WHEN** a client calls `GET /users/U/bets`
- **THEN** the response contains exactly B then A

#### Scenario: Mixed statuses
- **GIVEN** user U has one `ACCEPTED`, one `REJECTED` and one `WON` bet
- **WHEN** a client calls `GET /users/U/bets`
- **THEN** all three are listed with their statuses; only the rejected one carries `rejectionReason`, and only the won one carries `payout`

#### Scenario: No bets
- **WHEN** a client calls `GET /users/{id}/bets` for a user without bets
- **THEN** the response is HTTP 200 with `[]`

### Requirement: Documented read API
The OpenAPI description at `/v3/api-docs` SHALL include `GET /bets/{id}` and `GET /users/{id}/bets` with their response schemas and the 400 and 404 responses.

#### Scenario: Endpoints documented
- **WHEN** a client fetches `/v3/api-docs`
- **THEN** it contains `GET /bets/{id}` including its 404 response and `GET /users/{id}/bets`
