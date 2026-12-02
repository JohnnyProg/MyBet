# Tasks

## 1. Prerequisites and repository housekeeping

- [x] 1.1 Install JDK 21 in the WSL environment (installed via apt: `openjdk-21-jdk-headless`) and verify `java -version` reports 21
- [x] 1.2 Add root `.gitignore` (Maven `target/`, IDE files, `.env`, OS files) and verify `git status` no longer lists ignored paths after a test `mkdir target`
- [x] 1.3 Add a note to `openspec/CLAUDE.md` (Architecture Invariant 1) that `adapters/in` / `adapters/out` map to Java packages `adapters.inbound` / `adapters.outbound` because `in` is a keyword; verify by reading the diff

## 2. Maven build foundation

- [x] 2.1 Generate the Maven Wrapper (`only-script` type) with the official Maven Docker image (design D13), pin the Maven 3.9.x `distributionUrl` and `distributionSha256Sum` in `.mvn/wrapper/maven-wrapper.properties`, and verify `./mvnw --version` reports that Maven version and Java 21
- [x] 2.2 Create root `pom.xml` (design D1/D2): parent `spring-boot-starter-parent` 3.5.x, group `pl.betstream`, packaging `pom`, `java.version` 21, the five `<modules>`, ArchUnit in `dependencyManagement`, Failsafe in `pluginManagement`, Enforcer rules for Java ≥ 21 and Maven ≥ 3.9; add minimal placeholder `pom.xml` in each module directory; verify `./mvnw validate` lists exactly the root and five modules, and that running it with a JDK < 21 (e.g. via `docker run … maven:3.9-eclipse-temurin-17`) fails with the Enforcer message

## 3. `common-events` module

- [x] 3.1 Complete `common-events/pom.xml` as a plain JAR with only JUnit (test) dependencies, base package `pl.betstream.events` (`package-info.java`) and a trivial smoke test; verify `./mvnw -pl common-events verify` passes and `./mvnw -pl common-events dependency:tree -Dscope=runtime` shows no Spring/JPA/Kafka artifacts

## 4. Service skeletons

- [x] 4.1 Create `bet-service` (design D3–D5): `pom.xml` with `spring-boot-starter-web`, `spring-boot-starter-actuator`, `spring-boot-starter-test` + `archunit-junit5` (test) and `spring-boot-maven-plugin`; `BetServiceApplication` in `pl.betstream.bet`; `package-info.java` in `domain`, `application`, `adapters.inbound`, `adapters.outbound`; `application.yml` (name, port 8082, health exposure); `ApplicationContextTest` and `ArchitectureTest`. Verify: `./mvnw -pl bet-service -am verify` passes and produces an executable JAR in `bet-service/target/`; `./mvnw -pl bet-service spring-boot:run` + `curl localhost:8082/actuator/health` returns `UP`; temporarily adding a Spring import to a `domain` class makes `./mvnw -pl bet-service test` fail naming the class (then remove it)
- [x] 4.2 Create `wallet-service` the same way (package `pl.betstream.wallet`, port 8083); verify `./mvnw -pl wallet-service -am verify` passes and `java -jar wallet-service/target/*.jar` answers `UP` on `localhost:8083/actuator/health`
- [x] 4.3 Create `settlement-service` the same way (package `pl.betstream.settlement`, port 8084); verify `./mvnw -pl settlement-service -am verify` passes and its health endpoint on 8084 answers `UP`
- [x] 4.4 Create `odds-feed` the same way (package `pl.betstream.oddsfeed`, port 8081); verify `./mvnw -pl odds-feed -am verify` passes and its health endpoint on 8081 answers `UP`
- [x] 4.5 Verify the whole build: `./mvnw clean verify` exits 0; `javap -v` on one class from each module reports `major version: 65`; all four services started together from their JARs each answer `UP` on their own port

## 5. Local infrastructure (Docker Compose)

- [x] 5.1 Add `infra/postgres/init/01-create-databases.sh` creating roles `bet`, `wallet`, `settlement` and databases `bet_db`, `wallet_db`, `settlement_db` with `REVOKE CONNECT … FROM PUBLIC` (design D8), passwords taken from env; verify with `bash -n` and shellcheck (via Docker if not installed)
- [x] 5.2 Add `docker-compose.yml` with `kafka` (apache/kafka, KRaft combined node, dual listeners, healthcheck — D6), `postgres` (init dir mounted, healthcheck), `redis` (AOF, healthcheck), `kafka-ui` (kafbat, depends on healthy kafka — D7), named volumes and `${VAR:-default}` ports/credentials (D10); add `.env.example` documenting every variable; verify `docker compose config --quiet` exits 0 and `docker compose up -d --wait` exits 0 with kafka/postgres/redis healthy
- [x] 5.3 Add `scripts/smoke-infra.sh` (design D11) with PASS/FAIL output for the Kafka round-trip on both listeners, `wallet` role access to `wallet_db` and denial on `bet_db`, Redis `PING`, and Kafka UI listing the `local` cluster, plus a `--down` option; verify it exits 0 on the running stack and exits non-zero when one guarantee is deliberately broken (e.g. `GRANT CONNECT ON DATABASE bet_db TO PUBLIC`, then revert)
- [x] 5.4 Verify persistence and overrides: a table created in `bet_db` survives `docker compose down` + `up`; with `POSTGRES_PORT=15432` in `.env` PostgreSQL answers on `localhost:15432` and `smoke-infra.sh` still passes; `docker compose down -v` removes the volumes

## 6. Local verification and CI

- [x] 6.1 Add `scripts/verify.sh` (design D11: `docker compose config --quiet` + `./mvnw -B -ntp verify`, `set -euo pipefail`); verify it exits 0 on the clean tree and non-zero after temporarily adding a failing test and, separately, after temporarily breaking `docker-compose.yml`
- [x] 6.2 Add `.github/workflows/ci.yml` (design D12: triggers push `main` + `pull_request`, concurrency group, temurin 21 with Maven cache, runs `./scripts/verify.sh`, uploads Surefire/Failsafe reports with `if: always()`); verify the workflow with `actionlint` (via Docker) and confirm it runs no command that is not in `verify.sh`

## 7. Documentation

- [ ] 7.1 Write root `README.md`: prerequisites (JDK 21, Docker Compose, curl, unzip), module overview with service ports, `./scripts/verify.sh`, `./mvnw verify`, running a service (`spring-boot:run` and `java -jar`) and checking health, `docker compose up -d --wait`, `./scripts/smoke-infra.sh`, infrastructure ports/credentials table, `.env` overrides, reset with `docker compose down -v`, Kafka UI URL, Docker fallback for running `./mvnw` without a local JDK; verify every documented command runs as written from a clean checkout

## Workflow follow-up

- Push to GitHub (branch `main`, or open a PR) and confirm the CI workflow runs green and the test-report artifact is attached; note the current local branch is `master`.
- Archive the change after review.
