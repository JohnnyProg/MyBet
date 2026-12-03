# Spec Delta

## MODIFIED Requirements

### Requirement: Local verification command
The repository SHALL provide one script that runs every check the CI workflow performs — full build with all tests, Docker Compose file validation, and validation of the observability configuration (Prometheus configuration and Grafana dashboard JSON) — and exits non-zero if any check fails.

#### Scenario: Local run
- **GIVEN** JDK 21 and Docker are available
- **WHEN** a developer runs `./scripts/verify.sh` at the repository root
- **THEN** the full build and tests run, the Compose file and the observability configuration are validated, and the script exits 0 only if all pass

#### Scenario: Broken dashboard JSON
- **GIVEN** the provisioned Grafana dashboard file is not valid JSON
- **WHEN** a developer runs `./scripts/verify.sh`
- **THEN** the script exits non-zero and names the file
