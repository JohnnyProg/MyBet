# Spec Delta

## ADDED Requirements

### Requirement: Read a wallet's ledger
`GET /wallets/{userId}/transactions` SHALL return HTTP 200 with a JSON array of the wallet's ledger entries, newest first. Each entry SHALL have `id`, `type`, `amount` (a JSON number with 2 decimal places), `betId` (null for `DEPOSIT`) and `createdAt`. It SHALL accept an optional `limit`, from 1 to 500 with a default of 100. A user without a wallet SHALL get HTTP 404; a non-UUID `{userId}` or an invalid `limit` SHALL get HTTP 400. All errors SHALL have a problem-details body.

#### Scenario: Deposit and reservation
- **GIVEN** user U deposited 100 and then had 30 reserved for bet B
- **WHEN** a client calls `GET /wallets/U/transactions`
- **THEN** the response is HTTP 200 with a `RESERVE` entry of 30.00 with bet id B first, then a `DEPOSIT` entry of 100.00 with `betId` null

#### Scenario: Unknown wallet
- **WHEN** a client calls `GET /wallets/{userId}/transactions` for a user who never deposited
- **THEN** the response is HTTP 404 with `Content-Type: application/problem+json`

#### Scenario: Limit applied
- **GIVEN** user U has 5 ledger entries
- **WHEN** a client calls `GET /wallets/U/transactions?limit=2`
- **THEN** the response contains the 2 newest entries
