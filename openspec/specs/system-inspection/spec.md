# system-inspection Specification

## Purpose

Read-only HTTP endpoints that expose a service's internal state, so operators and the Admin view can see what the system is doing: outbox records waiting for or already published to Kafka, and the list of all wallets.

## Requirements

### Requirement: Outbox records are inspectable
bet-service and wallet-service SHALL each provide `GET /admin/outbox`. It SHALL return HTTP 200 with a JSON array of that service's outbox records, newest first by creation time. Each record SHALL have `id`, `aggregateId`, `topic`, `messageKey`, `status` (`PENDING` or `SENT`), `createdAt`, `sentAt` (null while pending) and `payload` (the event JSON exactly as stored, as a string).

#### Scenario: Recent records
- **GIVEN** bet-service has stored outbox records for 3 placed bets
- **WHEN** a client calls `GET /admin/outbox` on bet-service
- **THEN** the response is HTTP 200 with the 3 records, newest first, each with topic `bet.placed`

#### Scenario: Pending record
- **GIVEN** a record the relay has not published yet
- **WHEN** a client reads the outbox
- **THEN** that record has status `PENDING` and `sentAt` null

### Requirement: Outbox inspection is bounded and filterable
`GET /admin/outbox` SHALL accept an optional `limit`, from 1 to 500 with a default of 50, and return at most that many records. It SHALL accept an optional `status` (`PENDING` or `SENT`) and return only records with that status. An invalid `limit` or `status` SHALL get HTTP 400 with a problem-details body.

#### Scenario: Limit applied
- **GIVEN** 80 outbox records exist
- **WHEN** a client calls `GET /admin/outbox?limit=10`
- **THEN** the response contains the 10 newest records

#### Scenario: Filter by status
- **WHEN** a client calls `GET /admin/outbox?status=PENDING`
- **THEN** every returned record has status `PENDING`

#### Scenario: Invalid parameters
- **WHEN** a client calls `GET /admin/outbox?limit=0` or `GET /admin/outbox?status=LOST`
- **THEN** the response is HTTP 400 with `Content-Type: application/problem+json`

### Requirement: Wallets are listable
wallet-service SHALL provide `GET /admin/wallets`. It SHALL return HTTP 200 with a JSON array of wallets, newest first by opening time, each with `userId`, `available`, `reserved` (JSON numbers with 2 decimal places) and `createdAt`. It SHALL accept an optional `limit`, from 1 to 500 with a default of 100; an invalid `limit` SHALL get HTTP 400 with a problem-details body.

#### Scenario: Two wallets
- **GIVEN** users A and B deposited, B after A
- **WHEN** a client calls `GET /admin/wallets`
- **THEN** the response is HTTP 200 with B's wallet first, then A's, each with its balances

#### Scenario: No wallets
- **WHEN** no user has deposited and a client calls `GET /admin/wallets`
- **THEN** the response is HTTP 200 with an empty array

### Requirement: Inspection never changes state
The inspection endpoints SHALL only read. Calling them SHALL not change any table, Redis key or Kafka topic, and SHALL not affect the outbox relay.

#### Scenario: Reading pending records
- **GIVEN** a `PENDING` outbox record
- **WHEN** a client calls `GET /admin/outbox` repeatedly
- **THEN** the record is still published by the relay exactly as it would be otherwise

### Requirement: Inspection endpoints documented
The inspection endpoints SHALL appear in each service's OpenAPI document under an `Admin` tag. Their descriptions SHALL say that they are unauthenticated and meant for local demo use only.

#### Scenario: Visible in Swagger
- **WHEN** a developer opens bet-service's or wallet-service's OpenAPI document
- **THEN** `GET /admin/outbox` (and, on wallet-service, `GET /admin/wallets`) is listed under the `Admin` tag
