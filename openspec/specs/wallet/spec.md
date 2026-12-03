# wallet Specification

## Purpose

Defines wallets in wallet-service, the owner of money in BetStream: depositing funds safely against retries, reading balances, the append-only ledger behind every balance change, and the guarantee that balances never go negative.

## Requirements

### Requirement: Deposit funds
`POST /wallets/{userId}/deposits` with header `Idempotency-Key` and JSON body `amount` SHALL add `amount` to the user's `available` balance, record one `DEPOSIT` ledger entry, and return HTTP 201 with JSON `depositId`, `userId`, `amount` and `createdAt` and a `Location` header `/wallets/{userId}`.

#### Scenario: Deposit into an existing wallet
- **GIVEN** user U's wallet has available 20.00 and reserved 0.00
- **WHEN** a client deposits 100 for U with a new `Idempotency-Key`
- **THEN** the response is HTTP 201 with amount 100.00, and `GET /wallets/U` returns available 120.00 and reserved 0.00

### Requirement: First deposit opens the wallet
A user without a wallet SHALL get one on their first successful deposit; no separate call is needed to open a wallet.

#### Scenario: New user deposits
- **GIVEN** user U has no wallet
- **WHEN** a client deposits 50 for U
- **THEN** the response is HTTP 201 and `GET /wallets/U` returns available 50.00 and reserved 0.00

#### Scenario: Two first deposits at once
- **GIVEN** user U has no wallet
- **WHEN** two deposits of 10 with different keys arrive for U at the same time
- **THEN** U ends up with exactly one wallet, and its available balance is 20.00 once both deposits have succeeded (a request that loses a concurrent update may be answered 409 and then succeeds when retried)

### Requirement: Deposit validation
A deposit SHALL be refused with HTTP 400 and a problem-details body naming the offending field when `Idempotency-Key` is missing, blank or longer than 100 characters, `{userId}` is not a UUID, or `amount` is missing, not greater than 0, has more than 2 decimal places, or exceeds 1000000.00. Nothing SHALL change.

#### Scenario: Invalid amount
- **WHEN** a client deposits 0, -5, 1.005 or 1000000.01
- **THEN** the response is HTTP 400 naming `amount`, and the wallet is unchanged

#### Scenario: Missing idempotency key
- **WHEN** a client deposits without an `Idempotency-Key` header
- **THEN** the response is HTTP 400 naming `Idempotency-Key`

### Requirement: Idempotent deposits
Repeating a deposit with the same `Idempotency-Key` and the same user and amount SHALL credit the wallet only once and return the original response. Reusing a key for a different user or amount SHALL be answered HTTP 422; a repeat while the first request is still in progress SHALL be answered HTTP 409. A refused or failed request SHALL leave the key reusable.

#### Scenario: Client retries a deposit
- **WHEN** the same deposit of 100 is sent twice with the same key
- **THEN** both responses are HTTP 201 with the same `depositId`, and the available balance grew by 100.00 only

#### Scenario: Key reused for another amount
- **GIVEN** a deposit of 100 succeeded with key K
- **WHEN** a deposit of 200 is sent with key K
- **THEN** the response is HTTP 422 and nothing is credited

#### Scenario: Refused request retried
- **GIVEN** a deposit with key K was refused (e.g. HTTP 409 on a concurrent update)
- **WHEN** the same deposit is sent again with key K
- **THEN** it is processed normally

### Requirement: Concurrent wallet updates
Two operations changing the same wallet at the same time SHALL never overwrite each other's effect. A deposit that loses such a conflict SHALL be retried by wallet-service against the current balance, a bounded number of times with growing pauses; only when every attempt loses SHALL it be answered HTTP 409 with a problem-details body, changing nothing.

#### Scenario: Lost update prevented
- **GIVEN** user U's wallet has available 0.00
- **WHEN** 10 deposits of 10 with different keys are sent concurrently and each one answered 409 is retried until it succeeds
- **THEN** available is 100.00 and the ledger has 10 `DEPOSIT` entries for U

#### Scenario: Conflicts resolved server-side
- **GIVEN** user U's wallet has available 0.00
- **WHEN** 5 deposits of 10 with different keys are sent concurrently
- **THEN** every response is HTTP 201 and available is 50.00

### Requirement: Read a wallet
`GET /wallets/{userId}` SHALL return HTTP 200 with JSON `userId`, `available` and `reserved`, amounts as JSON numbers with 2 decimal places. A user without a wallet SHALL get HTTP 404 and a non-UUID `{userId}` HTTP 400, both with a problem-details body.

#### Scenario: Existing wallet
- **GIVEN** user U deposited 100 and has 30 reserved for a bet
- **WHEN** a client calls `GET /wallets/U`
- **THEN** the response is HTTP 200 with available 70.00 and reserved 30.00

#### Scenario: Unknown wallet
- **WHEN** a client calls `GET /wallets/{userId}` for a user who never deposited
- **THEN** the response is HTTP 404 with `Content-Type: application/problem+json`

### Requirement: Append-only ledger
Every change of a wallet's balances SHALL be recorded, in the same database transaction, as exactly one ledger entry. Each entry SHALL carry its type, amount and creation time. The type SHALL be `DEPOSIT`, `RESERVE`, `PAYOUT` or `SETTLEMENT_LOSS`. Every type except `DEPOSIT` SHALL also carry the bet id. Ledger entries SHALL never be updated or deleted; the database SHALL refuse such changes.

#### Scenario: Deposit is recorded
- **WHEN** a deposit of 100 succeeds
- **THEN** the ledger contains one `DEPOSIT` entry of 100.00 for that wallet without a bet id

#### Scenario: Settlement is recorded
- **WHEN** bet B is paid out 63.00
- **THEN** the ledger contains one `PAYOUT` entry of 63.00 for that wallet with bet id B

#### Scenario: Bet entry without a bet id refused
- **WHEN** a `PAYOUT` or `SETTLEMENT_LOSS` entry without a bet id is inserted directly into `wallet_db`
- **THEN** the database rejects it

#### Scenario: Ledger entry cannot be changed
- **WHEN** an `UPDATE` or `DELETE` is run against a ledger entry in `wallet_db`
- **THEN** the database rejects it and the entry is unchanged

### Requirement: Balances never negative
`available` and `reserved` SHALL never be below 0. The database SHALL reject any write that would make either negative, independently of the application's own checks.

#### Scenario: Negative balance rejected by the database
- **WHEN** a write setting a wallet's `available` to -0.01 is run directly against `wallet_db`
- **THEN** the database rejects it

### Requirement: Wallets stored in wallet-service's own database
Wallets, the ledger and wallet-service's outbox SHALL live only in `wallet_db`, which only wallet-service uses.

#### Scenario: Schema created by wallet-service
- **WHEN** wallet-service starts against an empty `wallet_db`
- **THEN** the wallets, ledger and outbox tables exist in `wallet_db` and no table is created in another service's database

### Requirement: Redis unavailable for deposits
When Redis cannot be reached, a deposit SHALL be refused with HTTP 503 and a problem-details body, and nothing SHALL be credited. Reading a wallet SHALL keep working.

#### Scenario: Redis down
- **GIVEN** Redis is unreachable
- **WHEN** a client deposits 100
- **THEN** the response is HTTP 503 and the balance is unchanged, while `GET /wallets/{userId}` still answers 200

### Requirement: Documented wallet API
The OpenAPI description at `/v3/api-docs` of wallet-service SHALL include `POST /wallets/{userId}/deposits` (with the `Idempotency-Key` header and its 201, 400, 409, 422 and 503 responses) and `GET /wallets/{userId}` (with its 404 response).

#### Scenario: Endpoints documented
- **WHEN** a client fetches wallet-service's `/v3/api-docs`
- **THEN** it contains both endpoints with the listed headers and responses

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
