# Design

## Context

Greenfield: the repository (`/home/johnnyprog/projects/myBet`, git root) contains only `openspec/`. Motivation and scope: see proposal.md. Requirements: see `specs/build-system`, `specs/local-environment`, `specs/ci-pipeline`.

Constraints that shape the approach:
- Project rules (`openspec/CLAUDE.md`): Java 21, Spring Boot 3.x, Maven, hexagonal layout with a Spring/JPA/Kafka-free `domain`, database isolation per service, and "run relevant tests and stop" after each task.
- Everything CI does must also be doable locally (user requirement); CI is a convenience, not the only gate.
- Local machine: WSL2 with Docker available but **no JDK and no Maven installed**.
- Git: current branch is `master`, while the main branch is `main`; CI triggers target `main`.

## Goals / Non-Goals

**Goals:**
- A build layout that later stages extend by adding code and dependencies, not by restructuring.
- Architectural invariant #1 (clean `domain`) enforced by tests from day one.
- A local stack whose topology (host vs. container listeners, one DB per service) matches what services will need in later stages.
- One local command per concern: verify the code (`scripts/verify.sh`), verify the infrastructure (`scripts/smoke-infra.sh`), run a service (`./mvnw -pl <svc> spring-boot:run`).

**Non-Goals:**
- No JPA, Flyway, Kafka or Redis client dependencies in service modules yet — they arrive with the stage that uses them (keeps context-start tests infrastructure-free).
- No Testcontainers tests in this stage (no adapters to test yet); the Failsafe convention for them is reserved (D4).
- No Docker images for the services, no service containers in Compose.
- No observability stack.

## Decisions

### D1. Maven layout: root aggregator inheriting `spring-boot-starter-parent`
```
pom.xml                        packaging=pom, parent=spring-boot-starter-parent 3.5.x,
                               <modules> x5, <java.version>21</java.version>,
                               dependencyManagement (ArchUnit), pluginManagement, enforcer
mvnw, mvnw.cmd, .mvn/wrapper/maven-wrapper.properties
common-events/pom.xml          parent=root, jar, no Spring dependencies
<service>/pom.xml              parent=root, jar, spring-boot-starter-web + actuator,
                               spring-boot-starter-test + archunit-junit5 (test),
                               spring-boot-maven-plugin (repackage)
```
- Group `pl.betstream`, artifactIds = module directory names, version `0.1.0-SNAPSHOT`.
- *Why:* the Spring Boot parent gives managed versions for Spring, JUnit, Mockito, Testcontainers (later) and sane plugin defaults; the root POM is both aggregator and parent, so a version bump happens in one file.
- *Alternatives:* separate `betstream-parent` module plus aggregator — extra indirection with no benefit at 5 modules; importing `spring-boot-dependencies` BOM instead of inheriting the parent — needed only if we wanted our own corporate parent, and loses plugin defaults.
- The Spring Boot Maven plugin is declared only in service POMs, so `common-events` stays a plain library JAR. Inheriting the Spring parent adds no Spring *dependencies* to `common-events` (only version management), which satisfies the framework-free requirement.

### D2. Versions and Java enforcement
- Spring Boot: latest 3.5.x; ArchUnit: latest 1.x — pinned in root `pom.xml` properties.
- Maven: latest 3.9.x, pinned in `.mvn/wrapper/maven-wrapper.properties` together with `distributionSha256Sum`.
- `maven-compiler-plugin` uses `release=21` (set by the parent from `java.version`).
- `maven-enforcer-plugin` in the root: `requireJavaVersion [21,)` and `requireMavenVersion [3.9,)` bound to `validate`, so an old JDK fails before compilation with a readable message.
- *Trade-off vs Gradle:* Maven cannot auto-download a JDK; a JDK 21 install is a hard prerequisite (task 1.1, README).

### D3. Module and package naming
- Base packages: `pl.betstream.oddsfeed`, `pl.betstream.bet`, `pl.betstream.wallet`, `pl.betstream.settlement`; `pl.betstream.events` for `common-events`. *(Group/package prefix is an assumption — a mechanical rename if the user prefers another.)*
- Each service: `<Name>Application` main class at the base package, plus `domain`, `application`, `adapters/inbound`, `adapters/outbound`, each with a `package-info.java` (so empty packages survive in git and are documented).
- **`in` is a reserved Java keyword**, so a package literally named `adapters.in` cannot compile. Decision: `adapters.inbound` / `adapters.outbound` (kept symmetric). The rules file gets a one-line note so later tasks don't "fix" it back.
  - *Alternatives:* `adapters.in_` (non-idiomatic); `adapter.primary`/`adapter.secondary` (diverges from the rules' vocabulary).

### D4. Tests: architecture test, context test, Surefire/Failsafe split
- Each service gets `ArchitectureTest` (JUnit 5 + ArchUnit) asserting: classes in `..domain..` do not depend on `org.springframework..`, `jakarta.persistence..`, `org.apache.kafka..`; and `domain` does not depend on `application` or `adapters`. ArchUnit's failure message names the class and the dependency.
- Each service gets `ApplicationContextTest` (`@SpringBootTest`) proving the context starts without infrastructure.
- `common-events` gets a trivial smoke test so its test phase is exercised.
- Unit tests run with Surefire (`*Test`) in `test`; future Testcontainers tests will be named `*IT` and run with Failsafe in `integration-test`/`verify`. Failsafe is configured in `pluginManagement` now so later stages only add tests.
- Each service has its own short `ArchitectureTest` with identical rules; a shared `testing-support` module can be extracted later.
  - *Alternatives:* test-jar from `common-events` — couples the events module to ArchUnit; a sixth module now — premature for four ~15-line files.

### D5. Local service runtime: fixed ports + actuator health
- `application.yml` per service: `spring.application.name`, `server.port` (odds-feed 8081, bet 8082, wallet 8083, settlement 8084), `management.endpoints.web.exposure.include=health`.
- Dependencies `spring-boot-starter-web` and `spring-boot-starter-actuator` — the minimum for an observable "it runs" check; neither needs external infrastructure.
- Run: `./mvnw -pl <svc> spring-boot:run` or `java -jar <svc>/target/<svc>-0.1.0-SNAPSHOT.jar`. Port overridable with `--server.port=…` / `SERVER_PORT`.
- *Why fixed distinct ports:* all four plus Kafka UI (8080) can run at once; later stages need exactly that.
- `-am` is used in documented per-module commands so that, once services depend on `common-events`, single-module commands keep working.

### D6. Kafka: official `apache/kafka` image, single combined node
- Image `apache/kafka` (Kafka 4.x, ZooKeeper code removed entirely). `KAFKA_PROCESS_ROLES=broker,controller`, fixed `CLUSTER_ID`, replication factors 1 for internal topics.
- Listeners: `PLAINTEXT_HOST://0.0.0.0:9092` advertised as `localhost:${KAFKA_PORT}`, `PLAINTEXT://0.0.0.0:29092` advertised as `kafka:29092`, `CONTROLLER://:9093`.
- `auto.create.topics.enable=false` — topics will be created explicitly by later stages (contract-first rule); the smoke check creates its own test topic.
- Healthcheck: `/opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server localhost:29092`.
- *Alternatives:* `bitnami/kafka` — Bitnami moved most images behind a paid catalog in 2025; `confluentinc/cp-kafka` — heavier. The Apache image is minimal and upstream.

### D7. Kafka UI: `kafbat/kafka-ui`
- Maintained fork of the abandoned `provectuslabs/kafka-ui`. Configured via env (`KAFKA_CLUSTERS_0_NAME=local`, `KAFKA_CLUSTERS_0_BOOTSTRAPSERVERS=kafka:29092`), `depends_on: kafka: condition: service_healthy`, host port `${KAFKA_UI_PORT:-8080}`.

### D8. PostgreSQL: one instance, three databases, three roles
- Image `postgres:17-alpine`. Superuser from env (`POSTGRES_USER`/`POSTGRES_PASSWORD`).
- Init script `infra/postgres/init/01-create-databases.sh` (shell, so passwords come from env vars): for each `<svc>` of `bet`, `wallet`, `settlement` → `CREATE ROLE <svc> LOGIN PASSWORD …; CREATE DATABASE <svc>_db OWNER <svc>; REVOKE CONNECT ON DATABASE <svc>_db FROM PUBLIC;` (database names `bet_db`, `wallet_db`, `settlement_db` follow the project context) — the `REVOKE` is what makes cross-database connections fail.
- *Why separate databases over schemas:* `CLAUDE.md` allows either; databases give stronger isolation (no cross-schema joins at all) at zero extra cost locally, and map 1:1 to separate instances in production.
- *Alternative:* one container per service DB — triples memory use for no local benefit.
- Init scripts run only on an empty volume → README documents `docker compose down -v` to re-run.
- Healthcheck: `pg_isready`.

### D9. Redis
- `redis:7-alpine` with `--appendonly yes` for persistence; healthcheck `redis-cli ping`.

### D10. Compose conventions
- `docker-compose.yml` at root; Compose project name `betstream`; named volumes `kafka-data`, `postgres-data`, `redis-data`; all ports and credentials as `${VAR:-default}` so the stack works without `.env`.
- `.env.example` committed, `.env` git-ignored. Default credentials are dev-only and say so.

### D11. Local verification scripts (`scripts/`)
- **`scripts/verify.sh`** — `set -euo pipefail`; runs `docker compose config --quiet` then `./mvnw -B -ntp verify`. This is the single source of truth for "is the change green"; CI calls it unchanged. It does not need the stack running.
- **`scripts/smoke-infra.sh`** — `docker compose up -d --wait`, then checks, each printed as PASS/FAIL, overall exit code non-zero on any FAIL:
  1. Kafka round-trip via `docker compose exec kafka` console tools against `kafka:29092`, and a topic listing against `localhost:9092` from the host side, using a throwaway `apache/kafka` container on the host network (so no host Kafka CLI is needed).
  2. PostgreSQL: `psql` as `wallet` into `wallet_db` creates and drops a table; `psql` as `wallet` into `bet_db` must fail with a permission error.
  3. Redis: `redis-cli ping` returns `PONG`.
  4. Kafka UI: `curl` on `http://localhost:${KAFKA_UI_PORT}` returns HTTP 200, and its clusters API lists `local` as online.
- Option `--down` tears the stack down at the end; default leaves it running for development.
- Only Docker and `curl` are required on the host — all client tools run inside containers.
- *Alternatives:* a `Makefile` — less portable on Windows/without make, and adds no value over two scripts; Testcontainers tests for infra — would test throwaway containers, not the Compose stack developers actually use.

### D12. CI: single job calling `verify.sh`
- `.github/workflows/ci.yml`, triggers: `push` to `main`, `pull_request`; concurrency group per ref with cancel-in-progress.
- Steps: checkout → `actions/setup-java` (temurin 21, `cache: maven`) → `./scripts/verify.sh` → `actions/upload-artifact` of `**/target/surefire-reports/` and `**/target/failsafe-reports/` with `if: always()`.
- No checks exist in CI that are not in `verify.sh` (ci-pipeline spec "CI parity"). `smoke-infra.sh` is not run in CI this stage; it can be added as a second job later without changing the scripts.

### D13. Bootstrapping without a local JDK/Maven
- The wrapper is generated once with the official Maven image: `docker run --rm -v "$PWD":/w -w /w maven:3.9-eclipse-temurin-21 mvn -N wrapper:wrapper -Dtype=only-script -Dmaven=<ver>`. The `only-script` type downloads Maven directly with checksum verification and keeps no binary `maven-wrapper.jar` in the repo.
- The pinned `distributionSha256Sum` is the checksum of the `-bin.zip`. `mvnw` silently switches to the `.tar.gz` when `unzip` is missing, which then fails checksum validation — so `unzip` is a host prerequisite (the `.zip` must stay: `mvnw.cmd` and hosts with `unzip` require it).
- Running `./mvnw` then requires JDK 21 locally (task 1.1). Fallback documented in README: run any `./mvnw` command inside the same Maven image with the project mounted.

## Risks / Trade-offs

- [`in` is a Java keyword, so the literal `adapters.in` package from the rules is impossible] → `adapters.inbound`/`adapters.outbound` plus a note in the rules file.
- [No JDK in WSL blocks the local test gate; Maven cannot auto-provision a JDK] → task 1.1 installs JDK 21; Enforcer gives a clear error if the wrong JDK is used; Docker fallback in README.
- [Inheriting `spring-boot-starter-parent` ties `common-events` to Spring Boot's version management] → only versions, not dependencies; the dependency-tree check in the spec guards against leakage.
- [Duplicated ArchUnit rules across four services drift] → identical short files now; extract a shared test module when a second shared test utility appears.
- [Kafka `CLUSTER_ID` is fixed in Compose] → fine for a single dev node; changing it requires `down -v`.
- [Postgres init script only runs on first start] → README and smoke script output point to `docker compose down -v` to reset.
- [Smoke script depends on container exec and Docker networking details] → keeps host requirements to Docker + `curl`; failures print which check failed and the command used.
- [Branch is `master` but CI listens on `main`] → pushes to `master` will only be checked via PRs; user renames the branch or adjusts the trigger.

## Migration Plan

Not applicable (no existing system). Rollback = revert the commit / `docker compose down -v`.
