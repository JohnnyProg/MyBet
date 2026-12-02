# ci-pipeline Specification

## Purpose

Defines the automated GitHub Actions check that builds and tests every change, using the same verification command developers run locally, so a pull request cannot be merged without a green build.

## Requirements

### Requirement: Local verification command
The repository SHALL provide one script that runs every check the CI workflow performs — full build with all tests and Docker Compose file validation — and exits non-zero if any check fails.

#### Scenario: Local run
- **GIVEN** JDK 21 and Docker are available
- **WHEN** a developer runs `./scripts/verify.sh` at the repository root
- **THEN** the full build and tests run, the Compose file is validated, and the script exits 0 only if all pass

### Requirement: CI parity with local
The CI workflow SHALL perform its checks by running the local verification script, and SHALL NOT run checks that a developer cannot run with that script.

#### Scenario: Same result locally and in CI
- **GIVEN** a commit for which `./scripts/verify.sh` passes locally with JDK 21
- **WHEN** the CI workflow runs on that commit
- **THEN** the workflow passes

### Requirement: Build and test on every change
A GitHub Actions workflow SHALL run the local verification script with JDK 21 on every push to the default branch `master` and on every pull request.

#### Scenario: Pull request is checked
- **WHEN** a pull request is opened or updated
- **THEN** the workflow runs and reports its result on the pull request

#### Scenario: Push to the default branch is checked
- **WHEN** a commit is pushed to `master`
- **THEN** the workflow runs and reports its result on the commit

### Requirement: Failures fail the workflow
The workflow SHALL fail when compilation fails, any test fails, or the Docker Compose definition is invalid.

#### Scenario: Failing test
- **GIVEN** a change containing a failing test
- **WHEN** the workflow runs
- **THEN** the workflow run is marked failed

#### Scenario: Broken compose file
- **GIVEN** a change that makes `docker-compose.yml` invalid
- **WHEN** the workflow runs
- **THEN** the workflow run is marked failed

### Requirement: Test reports available
When the workflow finishes, test reports SHALL be downloadable from the run, including when tests failed.

#### Scenario: Reports after failure
- **GIVEN** a run in which a test failed
- **WHEN** a developer opens the run summary
- **THEN** an artifact containing the test reports is available for download
