# BetStream

Event-driven sports betting system: Java 21, Spring Boot 3, Kafka, PostgreSQL, Redis.
The full blueprint and the build roadmap are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

**Status:** stage 2. `odds-feed` simulates matches and live odds and publishes them to Kafka;
`bet-service` keeps a match catalog in PostgreSQL and the latest odds in Redis and serves both over
REST. `wallet-service` and `settlement-service` are still skeletons.

## Prerequisites

| Tool | Why |
|---|---|
| JDK 21 | builds and runs the services (`java -version` must report 21) |
| Docker with Compose v2 | local infrastructure; integration tests (Testcontainers); client tools used by the smoke check |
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

Unit tests are named `*Test` (Surefire) and need nothing but a JDK. Integration tests are named
`*IT` and run with Failsafe in the `verify` phase. They start their own Kafka, PostgreSQL and Redis
containers with Testcontainers, using the same images as `docker-compose.yml`, so **`./mvnw verify`
and `./scripts/verify.sh` need a running Docker daemon** but not the Compose stack. The first run
pulls the images. Docker Desktop with WSL integration works without extra settings; Testcontainers
finds it through `/var/run/docker.sock`.

```bash
./mvnw test                            # unit tests only, no Docker needed
./mvnw verify -DskipITs                # build without integration tests
```

## Run a service locally

`odds-feed` and `bet-service` connect to the local stack with its default settings, so start it
first. `wallet-service` and `settlement-service` need nothing.

```bash
docker compose up -d --wait
./mvnw -pl bet-service -am spring-boot:run   # -am also builds common-events, which the service uses
curl localhost:8082/actuator/health          # {"status":"UP"}
```

Or from the packaged JAR:

```bash
./mvnw package -DskipTests
java -jar bet-service/target/bet-service-0.1.0-SNAPSHOT.jar
java -jar bet-service/target/bet-service-0.1.0-SNAPSHOT.jar --server.port=9082   # another port
```

All four services can run at the same time; each has its own port (table above).
Connection settings follow Spring Boot's standard properties, so environment variables such as
`SPRING_KAFKA_BOOTSTRAP_SERVERS`, `SPRING_DATASOURCE_URL` or `SPRING_DATA_REDIS_HOST` override them.

## Live odds: odds-feed and bet-service

Run both against the stack, each in its own terminal:

```bash
docker compose up -d --wait
./mvnw -pl odds-feed -am spring-boot:run      # port 8081
./mvnw -pl bet-service -am spring-boot:run    # port 8082
```

### odds-feed: the simulator

odds-feed keeps a number of matches running. Each goes `CREATED` → `STARTED` → `FINISHED` with a
random result (`1`, `X` or `2`), and a finished match is replaced by a new one. While a match has not
finished, odds-feed publishes new 1X2 odds at a fixed interval. Each match has its own odds version,
starting at 1 and increasing by 1 with every update. Matches live in memory only: a restart starts
new ones, and matches of the previous run stay unfinished in bet-service's catalog.

| Property (`betstream.simulation.*`) | Default | Meaning |
|---|---|---|
| `matches` | `5` | unfinished matches kept running |
| `pre-match-delay` | `30s` | creation → kickoff (`STARTED`) |
| `match-duration` | `120s` | kickoff → `FINISHED` |
| `odds-interval` | `3s` | time between odds updates of a match |
| `tick` | `500ms` | how often the simulation advances |

With the defaults a match lasts about 2.5 minutes. For a quick demo:

```bash
java -jar odds-feed/target/odds-feed-0.1.0-SNAPSHOT.jar \
  --betstream.simulation.pre-match-delay=5s \
  --betstream.simulation.match-duration=20s \
  --betstream.simulation.odds-interval=1s
BETSTREAM_SIMULATION_MATCHES=2 java -jar odds-feed/target/odds-feed-0.1.0-SNAPSHOT.jar   # or via environment
```

If Kafka is down, odds-feed keeps simulating, logs every event it cannot publish (with match id and
type), and publishes again once Kafka is back.

### Kafka topics

| Topic | Payload (`common-events`) | Key | Producer | Consumer group |
|---|---|---|---|---|
| `match.events` | `MatchEvent`: `CREATED` / `STARTED` / `FINISHED`, teams, kickoff, result | `matchId` | odds-feed | `bet-service` |
| `odds.updated` | `OddsUpdatedEvent`: market `1X2`, prices of `1` / `X` / `2`, version | `matchId` | odds-feed | `bet-service` |

odds-feed creates both topics (3 partitions each) on startup if they are missing; the broker never
creates topics automatically. Payloads are plain JSON without type headers. Watch them in Kafka UI
at <http://localhost:8080> (*Topics* → topic → *Messages*). bet-service reads both topics from the
earliest offset on its first start. An unreadable event is logged with topic, partition and offset
and skipped.

### bet-service API

| Endpoint | Source | Responses |
|---|---|---|
| `GET /matches` | PostgreSQL (`bet_db.matches`) | `200`: all matches by kickoff, then id; `[]` if none |
| `GET /matches/{id}/odds` | Redis only, never the database | `200`: latest odds; `404` if none; `400` if `{id}` is not a UUID |

```bash
curl -s localhost:8082/matches
curl -s localhost:8082/matches/<matchId>/odds
# {"matchId":"…","market":"1X2","odds":{"1":2.54,"X":3.79,"2":2.55},"version":9,"updatedAt":"2026-12-02T16:10:29.753Z"}
```

Errors are problem details (`application/problem+json`). Swagger UI is at
<http://localhost:8082/swagger-ui.html> (*Try it out* calls the API) and the OpenAPI description at
<http://localhost:8082/v3/api-docs>.

A match's status only moves forward and the odds cache only accepts a higher version, so repeated
or out-of-order events never undo newer state.

### Inspecting the odds cache

bet-service keeps the latest odds of each match in a Redis hash `odds:{matchId}`, written by an atomic
Lua compare-and-set (`bet-service/src/main/resources/redis/odds-cas.lua`):

```bash
docker compose exec redis redis-cli --scan --pattern 'odds:*'
docker compose exec redis redis-cli HGETALL odds:<matchId>
# version 9, market 1X2, 1 2.54, X 3.79, 2 2.55, updatedAt 2026-12-02T16:10:29.753Z
```

The match catalog is in PostgreSQL; Flyway creates its table on bet-service's first start:

```bash
docker compose exec postgres psql -U bet -d bet_db -c 'SELECT status, result, count(*) FROM matches GROUP BY 1, 2'
```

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

Kafka topics are never created automatically (`auto.create.topics.enable=false`). The service that
produces to a topic creates it (see [Kafka topics](#kafka-topics)).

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
would fail. Integration tests cannot start their containers from inside it, so skip them there:

```bash
docker run --rm -u "$(id -u):$(id -g)" -e MAVEN_CONFIG=/tmp/.m2 -v "$PWD":/w -w /w \
  maven:3.9.16-eclipse-temurin-21 mvn -B -Duser.home=/tmp verify -DskipITs
```

Dependencies are downloaded again on every run, because the image's Maven cache is not kept between runs.

## CI

GitHub Actions (`.github/workflows/ci.yml`) runs `./scripts/verify.sh` with JDK 21 on every push
to `master` and on every pull request, and uploads the test reports. The GitHub runner provides
Docker, so the integration tests run there too. It runs nothing that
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
