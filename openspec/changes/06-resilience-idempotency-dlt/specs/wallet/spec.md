## MODIFIED Requirements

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
