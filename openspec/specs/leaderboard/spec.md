# leaderboard Specification

## Purpose

Defines the winners' leaderboard: a Redis ranking of users by their total winnings from settled bets, and `GET /leaderboard`, which reads the top of that ranking without querying the database.

## Requirements

### Requirement: Winnings counted on won bets
When bet-service consumes a `bet.settled` event with outcome `WON`, it SHALL add the event's payout to the user's leaderboard score. Lost bets SHALL NOT change the leaderboard. Scores SHALL be exact to the cent.

#### Scenario: Two wins
- **GIVEN** user U is not on the leaderboard
- **WHEN** `WON` settlements with payouts 105.00 and 0.10 for two different bets of U are consumed
- **THEN** U's total winnings on the leaderboard are exactly 105.10

#### Scenario: Loss not counted
- **WHEN** a `LOST` settlement of user U is consumed
- **THEN** U's leaderboard score is unchanged

### Requirement: Each win counted once
A bet's payout SHALL be added to the leaderboard at most once, however often its `bet.settled` event is delivered. It SHALL still be added when a previous delivery updated the bet's status but failed to update the leaderboard.

#### Scenario: Duplicate bet.settled
- **GIVEN** bet B of user U won 105.00 and was counted
- **WHEN** the same `bet.settled` event for B is consumed again
- **THEN** U's total winnings stay 105.00

#### Scenario: Leaderboard update failed the first time
- **GIVEN** bet B is already `WON` in `bet_db`, but its payout was never added to the leaderboard because Redis was unavailable
- **WHEN** the `bet.settled` event for B is consumed again with Redis available
- **THEN** B's payout is added to the leaderboard exactly once

### Requirement: Read the leaderboard
`GET /leaderboard?limit={n}` SHALL return HTTP 200 with a JSON array of the top `n` users by total winnings, highest first, each with `rank` (starting at 1), `userId` and `totalWinnings` (a JSON number with 2 decimal places). Users with equal winnings SHALL be ordered deterministically. `limit` SHALL default to 10 and SHALL be between 1 and 100; otherwise the response SHALL be HTTP 400 with a problem-details body. An empty leaderboard SHALL give `[]`.

#### Scenario: Top winners
- **GIVEN** user U won 105.00, user V won 300.00 and user W won 50.00
- **WHEN** a client calls `GET /leaderboard?limit=2`
- **THEN** the response is V with rank 1 and 300.00, then U with rank 2 and 105.00

#### Scenario: Invalid limit
- **WHEN** a client calls `GET /leaderboard?limit=0` or `GET /leaderboard?limit=101`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json`

#### Scenario: Empty leaderboard
- **WHEN** a client calls `GET /leaderboard` before any bet was won
- **THEN** the response is HTTP 200 with `[]`

### Requirement: Leaderboard served from Redis
`GET /leaderboard` SHALL read only from Redis, never from the database. When Redis is unavailable it SHALL answer HTTP 503 with a problem-details body.

#### Scenario: Redis down
- **GIVEN** Redis is unavailable
- **WHEN** a client calls `GET /leaderboard`
- **THEN** the response is HTTP 503 with `Content-Type: application/problem+json`

### Requirement: Documented leaderboard API
The OpenAPI description at `/v3/api-docs` SHALL include `GET /leaderboard` with its `limit` parameter, its response schema and its 400 and 503 responses.

#### Scenario: Endpoint documented
- **WHEN** a client fetches `/v3/api-docs`
- **THEN** it contains `GET /leaderboard` with the `limit` parameter
