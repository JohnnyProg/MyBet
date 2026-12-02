# Proposal

## Why

BetStream (Stage 1) has no code yet: the repository holds only OpenSpec planning files. Every later stage (event contracts, odds feed, bet placement, wallet, settlement) needs a shared build, a reproducible local runtime for Kafka/PostgreSQL/Redis, and an automated quality gate — one that a developer can run on their own machine just as well as in CI — so these must exist before any business logic is written.

## What Changes

- Add a multi-module Maven build at the repository root: an aggregator `pom.xml`, a Maven Wrapper (`./mvnw`) pinned to one Maven version, Java 21, and dependency versions managed in one place.
- Add five empty module skeletons:
  - `common-events` — plain Java library (no Spring) that will hold Kafka event contracts.
  - `odds-feed`, `bet-service`, `wallet-service`, `settlement-service` — Spring Boot 3.x applications, each laid out in hexagonal packages (`domain`, `application`, `adapters/in`, `adapters/out`) with an automated check that `domain` stays free of Spring/JPA/Kafka. Each runs locally on its own fixed port and exposes a health endpoint.
- Add `docker-compose.yml` that starts locally:
  - Kafka in KRaft mode (single node, no ZooKeeper), reachable from the host and from other containers.
  - PostgreSQL with three isolated databases — `bet_db`, `wallet_db` and `settlement_db` — each owned by its own user (`bet`, `wallet`, `settlement`).
  - Redis.
  - Kafka UI connected to the broker.
- Add local verification tooling:
  - `scripts/verify.sh` — the single command that runs every check CI runs (build, tests, Compose file validation).
  - `scripts/smoke-infra.sh` — starts the Compose stack and checks Kafka, PostgreSQL isolation, Redis and Kafka UI automatically.
- Add a GitHub Actions workflow that runs `scripts/verify.sh` on every push to the default branch (`master`) and every pull request.
- Add root housekeeping: `.gitignore`, `.env.example`, and a README on how to build, test and run everything locally.
- Note in the project rules file (`openspec/CLAUDE.md`) that the `adapters/in` / `adapters/out` layers map to the Java packages `adapters.inbound` / `adapters.outbound` (`in` is a Java keyword).

Out of scope: any business logic, Kafka topics/event classes, DB schemas/migrations, outbox or idempotency tables, Testcontainers-based integration tests, observability stack (OpenTelemetry/Prometheus/Grafana/Tempo), container images for the services, and deployment.

## Capabilities

### New Capabilities
- `build-system`: The multi-module Maven build — which modules exist, how they are built, tested and run locally with the wrapper, the Java version, and the structural rules every module follows.
- `local-environment`: The local infrastructure stack started with Docker Compose — Kafka (KRaft), PostgreSQL with per-service databases, Redis and Kafka UI — including connectivity and isolation guarantees and an automated local smoke check.
- `ci-pipeline`: The automated GitHub Actions check that builds and tests every change using the same command developers run locally.

### Modified Capabilities
<!-- None: there are no existing specs. -->

## Impact

- New files at repository root (`/home/johnnyprog/projects/myBet`): `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/`, the five module directories (each with its own `pom.xml`), `docker-compose.yml`, `infra/`, `scripts/`, `.github/workflows/`, `.gitignore`, `.env.example`, `README.md`.
- New developer prerequisites: JDK 21 (not currently installed in this WSL environment), Docker with the Compose plugin (present), `curl`, and `unzip` (the Maven Wrapper verifies the checksum of the `.zip` distribution; without `unzip` it falls back to the `.tar.gz`, whose checksum differs, and fails).
- Local ports used by default: 9092 (Kafka), 5432 (PostgreSQL), 6379 (Redis), 8080 (Kafka UI), 8081–8084 (odds-feed, bet-service, wallet-service, settlement-service) — infrastructure ports overridable via `.env`.
- `openspec/CLAUDE.md` gains a one-line note on adapter package naming.
