# BetStream

Event-driven sports betting system: Java 21, Spring Boot 3, Kafka, PostgreSQL, Redis.
The full blueprint and the build roadmap are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

**Status:** stage 1, the skeleton. The multi-module build, local infrastructure and CI are in place;
the services do not contain business logic yet.

## Prerequisites

| Tool | Why |
|---|---|
| JDK 21 | builds and runs the services (`java -version` must report 21) |
| Docker with Compose v2 | local infrastructure; client tools used by the smoke check |
| `curl` | smoke check and health checks |
| `unzip` | the Maven Wrapper verifies the checksum of the `.zip` Maven distribution and needs `unzip` to use it |

You do not need Maven installed: `./mvnw` downloads the pinned version.
On Docker Desktop for macOS, `./scripts/smoke-infra.sh` needs host networking
(Settings → Resources → Network → *Enable host networking*). Linux and WSL work as they are.

## Quick start

```bash
./scripts/verify.sh            # everything CI checks: compose file + full build with tests
docker compose up -d --wait    # Kafka, PostgreSQL, Redis, Kafka UI
./scripts/smoke-infra.sh       # checks the running stack end to end
```

## Modules

| Module | Kind | Port | Base package |
|---|---|---|---|
| `common-events` | plain Java library: Kafka event contracts, no Spring/JPA/Kafka | – | `pl.betstream.events` |
| `odds-feed` | Spring Boot service | 8081 | `pl.betstream.oddsfeed` |
| `bet-service` | Spring Boot service | 8082 | `pl.betstream.bet` |
| `wallet-service` | Spring Boot service | 8083 | `pl.betstream.wallet` |
| `settlement-service` | Spring Boot service | 8084 | `pl.betstream.settlement` |

Each service is hexagonal: `domain`, `application`, `adapters.inbound`, `adapters.outbound`
(`adapters/in` and `adapters/out` in the project rules; `in` is a Java keyword).
An ArchUnit test in every service fails the build if `domain` depends on Spring, JPA or Kafka,
or on the outer layers.

## Build and test

```bash
./mvnw verify                          # all modules, all tests
./mvnw -pl bet-service -am verify      # one module (and what it depends on)
./scripts/verify.sh                    # what CI runs: compose validation + ./mvnw verify
```

Unit tests are named `*Test` (Surefire). Integration tests will be named `*IT` and run with Failsafe
in the `verify` phase.

## Run a service locally

```bash
./mvnw -pl bet-service spring-boot:run
curl localhost:8082/actuator/health          # {"status":"UP"}
```

Or from the packaged JAR:

```bash
./mvnw package
java -jar bet-service/target/bet-service-0.1.0-SNAPSHOT.jar
java -jar bet-service/target/bet-service-0.1.0-SNAPSHOT.jar --server.port=9082   # another port
```

All four services can run at the same time; each has its own port (table above).
They do not need the infrastructure stack yet.

## Local infrastructure

`docker-compose.yml` starts:

| Service | From the host | From other containers | Credentials (defaults) |
|---|---|---|---|
| Kafka (KRaft, no ZooKeeper) | `localhost:9092` | `kafka:29092` | – |
| PostgreSQL | `localhost:5432` | `postgres:5432` | see below |
| Redis | `localhost:6379` | `redis:6379` | – |
| Kafka UI | <http://localhost:8080> | – | – |

PostgreSQL has one database per service. Each is owned by its own role, and a role cannot connect to
another service's database:

| Database | Role / password |
|---|---|
| `bet_db` | `bet` / `bet` |
| `wallet_db` | `wallet` / `wallet` |
| `settlement_db` | `settlement` / `settlement` |
| (superuser) | `postgres` / `postgres`, for administration only |

Kafka topics are never created automatically (`auto.create.topics.enable=false`); create them explicitly.

```bash
docker compose up -d --wait           # start and wait until healthy
docker compose ps                     # status
docker compose logs -f kafka          # logs of one service
docker compose down                   # stop, keep data
docker compose down -v                # stop and delete all data
```

### Smoke check

`./scripts/smoke-infra.sh` starts the stack if needed and checks, printing PASS/FAIL for each:
a Kafka round trip through both listeners, that each database role can use its own database and is
refused on the others, Redis `PING`, and that Kafka UI shows the cluster online.
It exits non-zero if any check fails. Add `--down` to stop the stack afterwards.

### Overriding ports and passwords

Copy `.env.example` to `.env` and change what you need. Docker Compose and the smoke check both
read it. `.env` is git-ignored.

```bash
cp .env.example .env
```

The PostgreSQL init script (`infra/postgres/init/`) runs only when the data volume is empty. After
changing database passwords, recreate the volume with `docker compose down -v`.

## Without a local JDK

Any Maven command can run inside the official Maven image, which has the same Maven version as the
wrapper. Use `mvn` there, not `./mvnw`: the image has no `unzip`, so the wrapper's checksum check
would fail.

```bash
docker run --rm -u "$(id -u):$(id -g)" -e MAVEN_CONFIG=/tmp/.m2 -v "$PWD":/w -w /w \
  maven:3.9.16-eclipse-temurin-21 mvn -B -Duser.home=/tmp verify
```

Dependencies are downloaded again on every run, because the image's Maven cache is not kept between runs.

## CI

GitHub Actions (`.github/workflows/ci.yml`) runs `./scripts/verify.sh` with JDK 21 on every push
to `master` and on every pull request, and uploads the test reports. It runs nothing that
`./scripts/verify.sh` does not, so a change that is green locally is green in CI.

## Repository layout

```
pom.xml                      root build: modules, Java 21, managed versions, Enforcer
mvnw, .mvn/wrapper/          Maven Wrapper (pinned Maven + checksum)
common-events/ ...           modules (see table above)
docker-compose.yml           local infrastructure
.env.example                 overridable settings
infra/postgres/init/         creates the per-service databases and roles
scripts/verify.sh            local equivalent of CI
scripts/smoke-infra.sh       end-to-end check of the local infrastructure
docs/ARCHITECTURE.md         blueprint and roadmap
openspec/                    specs, changes and project rules (openspec/CLAUDE.md)
```
