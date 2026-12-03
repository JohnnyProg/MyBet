## MODIFIED Requirements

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
