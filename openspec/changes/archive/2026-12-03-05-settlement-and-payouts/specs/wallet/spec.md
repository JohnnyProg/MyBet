# Spec Delta

## MODIFIED Requirements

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
