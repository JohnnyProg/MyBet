# BetStream

Event-driven sports betting system: Java 21, Spring Boot 3, Kafka, PostgreSQL, Redis.
The full blueprint and the build roadmap are in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

**Status:** stage 5. `odds-feed` simulates matches and live odds and publishes them to Kafka;
`bet-service` keeps a match catalog and the latest odds, takes bets and streams their status live;
`wallet-service` holds user balances and reserves each bet's stake. The two settle every bet through
a choreography saga on Kafka (`bet.placed` → `wallet.funds-*` → `bet.accepted`). When a match
finishes, `settlement-service` decides every accepted bet (`bet.settled`): wallet-service pays out
winnings, bet-service marks the bet `WON` or `LOST` and keeps a Redis leaderboard of the top winners.
Stage 5b adds a small React UI to play with it (Client view) and to watch it work inside (Admin / X-Ray
view), and runs the whole system, including the services and the UI, with one `docker compose up`.

## Prerequisites

| Tool | Why |
|---|---|
| JDK 21 | builds and runs the services (`java -version` must report 21) |
| Docker with Compose v2 | the full local stack; integration tests (Testcontainers); client tools used by the smoke check |
| Node.js 22 (optional) | only to work on the UI outside Docker (`frontend/`, `npm run dev`) |
| `curl` | smoke check and health checks |
| `unzip` | the Maven Wrapper verifies the checksum of the `.zip` Maven distribution and needs `unzip` to use it |

You do not need Maven installed: `./mvnw` downloads the pinned version.
On Docker Desktop for macOS, `./scripts/smoke-infra.sh` needs host networking
(Settings → Resources → Network → *Enable host networking*). Linux and WSL work as they are.

## Quick start

```bash
docker compose up -d --build --wait   # infrastructure + all four services + the UI (first build takes a few minutes)
```

Then open <http://localhost:3000> (Client view: create a user, deposit, bet, watch the bet settle)
and <http://localhost:3000/admin> (Admin / X-Ray view). See [Demo UI](#demo-ui).
Metrics and traces are in Grafana at <http://localhost:3030>. See [Observability](#observability).

```bash
./scripts/verify.sh                   # everything CI checks: compose file, observability config, build with tests
./scripts/smoke-infra.sh              # starts only the infrastructure and checks it end to end
```

## Modules

| Module | Kind | Port | Base package |
|---|---|---|---|
| `common-events` | plain Java library: Kafka event contracts, no Spring/JPA/Kafka | – | `pl.betstream.events` |
| `odds-feed` | Spring Boot service | 8081 | `pl.betstream.oddsfeed` |
| `bet-service` | Spring Boot service | 8082 | `pl.betstream.bet` |
| `wallet-service` | Spring Boot service | 8083 | `pl.betstream.wallet` |
| `settlement-service` | Spring Boot service | 8084 | `pl.betstream.settlement` |
| `frontend` | React + TypeScript (Vite), served by Nginx; not a Maven module | 3000 | – |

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

All four services connect to the local infrastructure with their default settings. Start only the
infrastructure, so that no service container takes the ports:

```bash
docker compose up -d --wait kafka postgres redis kafka-ui   # infrastructure only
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

Run both against the infrastructure, each in its own terminal (or use the full Compose stack):

```bash
docker compose up -d --wait kafka postgres redis kafka-ui   # infrastructure only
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
| `match.events` | `MatchEvent`: `CREATED` / `STARTED` / `FINISHED`, teams, kickoff, result | `matchId` | odds-feed | `bet-service`, `settlement-service` |
| `odds.updated` | `OddsUpdatedEvent`: market `1X2`, prices of `1` / `X` / `2`, version | `matchId` | odds-feed | `bet-service` |
| `bet.placed` | `BetPlacedEvent`: bet, user, match, selection, stake, odds | `betId` | bet-service (outbox relay) | `wallet-service` |
| `wallet.funds-reserved` | `WalletFundsReservedEvent`: bet, user, amount reserved | `betId` | wallet-service (outbox relay) | `bet-service` |
| `wallet.funds-rejected` | `WalletFundsRejectedEvent`: bet, user, amount, `reason` (`INSUFFICIENT_FUNDS` / `WALLET_NOT_FOUND`) | `betId` | wallet-service (outbox relay) | `bet-service` |
| `bet.accepted` | `BetAcceptedEvent`: bet, user, match, selection, stake, odds | `matchId` | bet-service (outbox relay) | `settlement-service` |
| `bet.settled` | `BetSettledEvent`: bet, user, match, `outcome` (`WON` / `LOST`), payout | `betId` | settlement-service (outbox relay) | `wallet-service`, `bet-service` |

odds-feed creates `match.events` and `odds.updated`, bet-service creates `bet.placed` and
`bet.accepted`, wallet-service creates the two `wallet.funds-*` topics, and settlement-service
creates `bet.settled` (3 partitions each), on
startup if they are missing; a consumer started before the producer waits for its topics; the broker never creates topics automatically. Payloads are plain JSON without type headers. Watch them in Kafka UI
at <http://localhost:8080> (*Topics* → topic → *Messages*). bet-service reads both topics from the
earliest offset on its first start. A failing event is retried with exponential backoff and then
published to `<topic>.DLT` (an unreadable one at once), so it never blocks its partition; see
[docs/DESIGN_DECISIONS.md](docs/DESIGN_DECISIONS.md).

### bet-service API

| Endpoint | Source | Responses |
|---|---|---|
| `GET /matches` | PostgreSQL (`bet_db.matches`) | `200`: all matches by kickoff, then id; `[]` if none |
| `GET /matches/{id}/odds` | Redis only, never the database | `200`: latest odds; `404` if none; `400` if `{id}` is not a UUID; `503` if Redis is down |
| `GET /leaderboard?limit={n}` | Redis only, never the database | `200`: top `n` winners (default 10); `400` if `limit` is not 1–100; `503` if Redis is down; see [Leaderboard](#leaderboard) |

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

## Placing bets

bet-service takes bets with `POST /bets`. The user is identified by the `X-User-Id` header (a UUID;
there is no real authentication yet), and every request carries an `Idempotency-Key` chosen by the
client (at most 100 characters; use a fresh UUID per bet). The body names the match, the selection
(`1`, `X` or `2`), the stake (greater than 0, at most 2 decimals) and `expectedOdds`, the price the
client saw in `GET /matches/{id}/odds`.

```bash
curl -s localhost:8082/matches/<matchId>/odds              # e.g. "1": 1.85
curl -si localhost:8082/bets \
  -H 'Content-Type: application/json' \
  -H 'X-User-Id: 2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b' \
  -H 'Idempotency-Key: 7c1e9a52-4b3f-4d8e-9f21-0a6b5c4d3e2f' \
  -d '{"matchId":"<matchId>","selection":"1","stake":50,"expectedOdds":1.85}'
# HTTP/1.1 202
# Location: /bets/373f1eae-1099-38d5-bbeb-d4c200f31028
# {"betId":"373f1eae-1099-38d5-bbeb-d4c200f31028","status":"PENDING"}
```

Sending the same request again with the same key returns the same `202` and `betId` and stores
nothing new, even if the odds have changed since. Every refusal is a problem-details body
(`application/problem+json`):

| Status | When | Body extras |
|---|---|---|
| `202` | bet stored as `PENDING`, or a repeat of an accepted request | `betId`, `status`; header `Location` |
| `400` | missing or invalid header or field | `errors: [{field, message}]` |
| `404` | the match is not in the catalog | `matchId` |
| `409` | the match is `FINISHED` | `reason: MATCH_FINISHED` |
| `409` | the price of the selection is not `expectedOdds` (or no odds yet) | `reason: ODDS_CHANGED`, `currentOdds`, `version` |
| `409` | a request with the same key is still being processed | `reason: REQUEST_IN_PROGRESS` |
| `422` | the key was already used by another user or with another body | – |
| `429` | more than 5 requests of this user in the current second | header `Retry-After: 1` |
| `503` | Redis is unavailable (see [Design decisions](#design-decisions)) | – |

```bash
# stale odds → 409 with the current prices; retry with them (the same key may be reused)
# {"title":"Odds changed","status":409,"reason":"ODDS_CHANGED","currentOdds":{"1":1.85,"X":3.34,"2":4.77},"version":2,…}

# too many bets in one second → 429
# HTTP/1.1 429
# Retry-After: 1
# {"title":"Too many requests","status":429,"detail":"too many bet requests from user …",…}
```

A refused request (400, 404, 409 other than "in progress", 422, 5xx) does not bind its key, so the
client can fix the request and send it again with the same key.

### Reading bets

| Endpoint | Responses |
|---|---|
| `GET /bets/{id}` | `200`: the bet with its `status` (`PENDING`, `ACCEPTED`, `REJECTED`) and, when rejected, `rejectionReason`; `404` if unknown; `400` if `{id}` is not a UUID |
| `GET /users/{id}/bets` | `200`: the user's bets, newest first; `[]` if none; `400` if `{id}` is not a UUID |

```bash
curl -s localhost:8082/bets/373f1eae-1099-38d5-bbeb-d4c200f31028
# {"id":"373f1eae-…","userId":"2e4f6a8c-…","matchId":"bd9cd251-…","selection":"1","stake":50.00,"odds":1.85,"status":"PENDING","createdAt":"2026-12-02T19:12:51.231266Z"}
curl -s localhost:8082/users/2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b/bets
```

### Behind the scenes

A bet and its `bet.placed` event are written to `bet_db` in one transaction: table `bets` and the
transactional outbox `outbox`. A relay inside bet-service publishes pending outbox records to Kafka
every 500 ms and marks them `SENT` once Kafka has acknowledged them:

```bash
docker compose exec postgres psql -U bet -d bet_db -c 'SELECT id, user_id, selection, stake, odds, status, created_at FROM bets ORDER BY created_at DESC LIMIT 5'
docker compose exec postgres psql -U bet -d bet_db -c 'SELECT aggregate_id, message_key, status, sent_at FROM outbox ORDER BY created_at DESC LIMIT 5'
docker compose exec postgres psql -U bet -d bet_db -c 'SELECT status, count(*) FROM outbox GROUP BY status'
```

The messages are on topic `bet.placed` in Kafka UI (<http://localhost:8080>, *Topics* → `bet.placed`
→ *Messages*), keyed by `betId`, or from the command line:

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic bet.placed --from-beginning --property print.key=true --timeout-ms 5000
```

If Kafka is down, bets are still accepted; their outbox records stay `PENDING` (the relay logs each
failed attempt) and are published as soon as Kafka is back, without restarting bet-service. Try it
with `docker compose stop kafka`, place a bet, check `outbox`, then `docker compose start kafka`.

Redis holds the idempotency keys and the rate-limit counters:

```bash
docker compose exec redis redis-cli --scan --pattern 'idem:*'
docker compose exec redis redis-cli GET idem:7c1e9a52-4b3f-4d8e-9f21-0a6b5c4d3e2f
# {"state":"DONE","fingerprint":"3e42d6fd…","betId":"373f1eae-1099-38d5-bbeb-d4c200f31028","status":"PENDING"}
docker compose exec redis redis-cli TTL idem:7c1e9a52-4b3f-4d8e-9f21-0a6b5c4d3e2f   # ~86400 (24 h)
docker compose exec redis redis-cli --scan --pattern 'rl:*'   # rl:bets:{userId}:{epochSecond}, gone after 2 s
```

### Settings

| Property | Default | Meaning |
|---|---|---|
| `betstream.bets.rate-limit.per-second` | `5` | `POST /bets` requests per user per second |
| `betstream.bets.idempotency.ttl` | `24h` | how long an accepted request is replayed for its key |
| `betstream.bets.idempotency.in-progress-ttl` | `30s` | how long a running request holds its key |
| `betstream.outbox.enabled` | `true` | run the outbox relay (`false` keeps records `PENDING` for inspection) |
| `betstream.outbox.poll-interval` | `500ms` | pause between relay runs |
| `betstream.outbox.batch-size` | `100` | records published per run |
| `betstream.outbox.send-timeout` | `5s` | how long one send waits for Kafka's acknowledgement |
| `betstream.stream.timeout` | `30m` | how long one `GET /bets/stream` connection stays open |
| `betstream.stream.heartbeat` | `15s` | interval of `:keep-alive` comments on the stream |
| `betstream.stream.queue-size` | `1000` | status events waiting to be sent; on overflow new ones are dropped and logged |
| `betstream.kafka.consumer.retry.max-retries` | `3` | retries of a failing event before it goes to `<topic>.DLT` |
| `betstream.kafka.consumer.retry.initial-interval` / `multiplier` / `max-interval` | `500ms` / `2.0` / `5s` | exponential backoff between those retries |
| `spring.data.redis.timeout` | `2s` | Redis command timeout; after it requests fail closed with `503` |

```bash
java -jar bet-service/target/bet-service-0.1.0-SNAPSHOT.jar --betstream.bets.rate-limit.per-second=20
BETSTREAM_OUTBOX_ENABLED=false java -jar bet-service/target/bet-service-0.1.0-SNAPSHOT.jar
```

## Wallets and bet acceptance

A placed bet is `PENDING` until wallet-service has tried to reserve its stake. Run all three
services against the infrastructure, each in its own terminal (or use the full Compose stack):

```bash
docker compose up -d --wait kafka postgres redis kafka-ui   # infrastructure only
./mvnw -pl odds-feed -am spring-boot:run        # port 8081
./mvnw -pl bet-service -am spring-boot:run      # port 8082
./mvnw -pl wallet-service -am spring-boot:run   # port 8083
```

### wallet-service API

| Endpoint | Responses |
|---|---|
| `POST /wallets/{userId}/deposits` | `201`: deposit credited (the first deposit opens the wallet), header `Location: /wallets/{userId}`; `400` invalid header or amount; `409` same key still in progress, or a concurrent change of the same wallet (retry with the same key); `422` key reused for another user or amount; `503` Redis is down |
| `GET /wallets/{userId}` | `200`: `available` and `reserved`; `404` if the user never deposited; `400` if `{userId}` is not a UUID |

A deposit needs an `Idempotency-Key` header (at most 100 characters) and an `amount` greater than 0
with at most 2 decimals, up to `1000000.00`. Repeating a request with the same key returns the
first result and credits nothing.

```bash
curl -si localhost:8083/wallets/2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b/deposits \
  -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: 5d0c2b7e-8a41-4f3e-9b6d-1c2e3f4a5b6c' \
  -d '{"amount":100}'
# HTTP/1.1 201
# Location: /wallets/2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b
# {"depositId":"4ceb7ab2-…","userId":"2e4f6a8c-…","amount":100.00,"createdAt":"2026-12-03T11:30:59.438074Z"}
curl -s localhost:8083/wallets/2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b
# {"userId":"2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b","available":100.00,"reserved":0.00}
```

### Following a bet

Place a bet as in [Placing bets](#placing-bets), then read it again. Within a second or two it is
`ACCEPTED` (the stake moved from `available` to `reserved`) or `REJECTED` with the reason:

```bash
curl -s localhost:8082/bets/<betId>
# {"id":"323d6c46-…","stake":30.00,"odds":1.96,"status":"ACCEPTED",…}
# {"id":"e7931824-…","stake":500.00,"odds":1.96,"status":"REJECTED","rejectionReason":"INSUFFICIENT_FUNDS",…}
# {"id":"c6db0545-…","stake":10.00,"odds":1.96,"status":"REJECTED","rejectionReason":"WALLET_NOT_FOUND",…}
curl -s localhost:8083/wallets/2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b
# {"userId":"2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b","available":70.00,"reserved":30.00}
```

`GET /bets/stream` pushes the same changes live as Server-Sent Events, so there is no need to poll.
Each event is named `bet-status`, its id is the bet id and its data is the bet as in `GET /bets/{id}`.
`?userId=` narrows the stream to one user; without it, every bet is sent. Only changes after
connecting are sent, and a repeated wallet outcome sends nothing. Keep it open in another terminal
while placing bets:

```bash
curl -N 'localhost:8082/bets/stream?userId=2e4f6a8c-1b3d-4e5f-9a7b-8c6d4e2f0a1b'
# :connected
#
# event:bet-status
# id:323d6c46-a2c0-3a53-b1a6-6d9de529e811
# data:{"id":"323d6c46-…","stake":30.00,"odds":1.96,"status":"PENDING",…}
#
# event:bet-status
# id:323d6c46-a2c0-3a53-b1a6-6d9de529e811
# data:{"id":"323d6c46-…","stake":30.00,"odds":1.96,"status":"ACCEPTED",…}
#
# :keep-alive
```

The stream closes after 30 minutes (`EventSource` clients in a browser reconnect on their own) and
sends a `:keep-alive` comment every 15 seconds. A slow or vanished client never delays or fails a bet.
Each bet-service instance streams only the changes it handles itself.

### The saga behind the scenes

wallet-service consumes `bet.placed` (group `wallet-service`) and, in one `wallet_db` transaction,
moves the stake from `available` to `reserved`, appends a `RESERVE` row to the ledger `transactions`
and stores its answer in its own outbox. Its relay publishes the answer to `wallet.funds-reserved` or
`wallet.funds-rejected`. bet-service consumes both and, in one `bet_db` transaction, changes the
bet's status and, for an accepted bet, writes `bet.accepted` to its outbox.

```bash
docker compose exec postgres psql -U wallet -d wallet_db -c 'SELECT user_id, available, reserved, version FROM wallets'
docker compose exec postgres psql -U wallet -d wallet_db -c 'SELECT type, amount, bet_id, created_at FROM transactions ORDER BY created_at'
docker compose exec postgres psql -U wallet -d wallet_db -c 'SELECT topic, message_key, status FROM outbox ORDER BY created_at DESC LIMIT 5'
docker compose exec postgres psql -U bet -d bet_db -c 'SELECT id, status, rejection_reason FROM bets ORDER BY created_at DESC LIMIT 5'
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic bet.accepted --from-beginning --property print.key=true --timeout-ms 5000   # key = matchId
```

The ledger is append-only: a database trigger refuses `UPDATE` and `DELETE` on `transactions`, and a
unique index allows one `RESERVE` row per bet. In Kafka UI (<http://localhost:8080>) the new topics
are `wallet.funds-reserved`, `wallet.funds-rejected` and `bet.accepted`. Bets placed before
wallet-service first ran are still processed: it reads `bet.placed` from the earliest offset, so
they become `ACCEPTED` or (usually, as nobody had a wallet yet) `REJECTED` with `WALLET_NOT_FOUND`.

If Kafka is down, bets are still taken and stay `PENDING`; once Kafka is back the saga completes
without restarting any service. Try it with `docker compose stop kafka`, place a bet, then
`docker compose start kafka` and watch the bet become `ACCEPTED`.

wallet-service's idempotency keys are in Redis under `idem:wallet:`:

```bash
docker compose exec redis redis-cli --scan --pattern 'idem:wallet:*'
```

### wallet-service settings

| Property | Default | Meaning |
|---|---|---|
| `betstream.wallet.idempotency.ttl` | `24h` | how long a deposit is replayed for its key |
| `betstream.wallet.idempotency.in-progress-ttl` | `30s` | how long a running deposit holds its key |
| `betstream.wallet.conflict-retry.max-attempts` | `5` | attempts of a reservation, settlement or deposit that loses an optimistic-lock conflict |
| `betstream.wallet.conflict-retry.initial-interval` / `multiplier` / `max-interval` | `20ms` / `2.0` / `500ms` | jittered exponential backoff between those attempts |
| `betstream.kafka.consumer.retry.max-retries` | `3` | retries of a failing event before it goes to `<topic>.DLT` |
| `betstream.kafka.consumer.retry.initial-interval` / `multiplier` / `max-interval` | `500ms` / `2.0` / `5s` | exponential backoff between those retries |
| `betstream.outbox.enabled` | `true` | run the outbox relay |
| `betstream.outbox.poll-interval` | `500ms` | pause between relay runs |
| `betstream.outbox.batch-size` | `100` | records published per run |
| `betstream.outbox.send-timeout` | `5s` | how long one send waits for Kafka's acknowledgement |

## Settlement, payouts and the leaderboard

When a match finishes, every accepted bet on it is decided: the bet on the result is `WON` with
payout `stake × odds`, cut to the cent (30.00 × 1.85 = 55.50), and every other bet is `LOST` with
payout 0. Run all four services against the infrastructure, each in its own terminal (or use the
full Compose stack):

```bash
docker compose up -d --wait kafka postgres redis kafka-ui   # infrastructure only
./mvnw -pl odds-feed -am spring-boot:run          # port 8081
./mvnw -pl bet-service -am spring-boot:run        # port 8082
./mvnw -pl wallet-service -am spring-boot:run     # port 8083
./mvnw -pl settlement-service -am spring-boot:run # port 8084
```

For a quicker demo, start odds-feed with short matches (see [the simulator](#odds-feed-the-simulator)),
e.g. `--betstream.simulation.pre-match-delay=5s --betstream.simulation.match-duration=90s`.

### Following a bet to WON or LOST

Deposit 100, then place two bets of 30 on different selections of one `STARTED` match as in
[Placing bets](#placing-bets). Both become `ACCEPTED` and the wallet shows `available` 40.00 and
`reserved` 60.00. Keep the stream open in another terminal; once odds-feed finishes the match,
it shows both bets settled:

```bash
curl -N 'localhost:8082/bets/stream?userId=4ef69c7e-62bc-4815-9015-92d6a8b80f99'
# … PENDING and ACCEPTED events of both bets, then:
# event:bet-status
# id:9de08fa1-f856-3227-becf-dec8f58073e7
# data:{"id":"9de08fa1-…","selection":"1","stake":30.00,"odds":1.85,"status":"WON","payout":55.50,…}
#
# event:bet-status
# id:c003d809-9896-3876-97b8-8519e78cb9ad
# data:{"id":"c003d809-…","selection":"2","stake":30.00,"odds":4.06,"status":"LOST","payout":0.00,…}
curl -s localhost:8082/bets/9de08fa1-f856-3227-becf-dec8f58073e7
# {"id":"9de08fa1-…","selection":"1","stake":30.00,"odds":1.85,"status":"WON","payout":55.50,…}
curl -s localhost:8083/wallets/4ef69c7e-62bc-4815-9015-92d6a8b80f99
# {"userId":"4ef69c7e-62bc-4815-9015-92d6a8b80f99","available":95.50,"reserved":0.00}
```

A won bet's stake leaves `reserved` and its payout (which includes the stake) is added to
`available`; a lost bet's stake leaves `reserved` and is gone. `payout` appears only on `WON` and
`LOST` bets. A repeated `bet.settled` changes nothing and sends no stream event.

### Leaderboard

`GET /leaderboard?limit={n}` (bet-service) lists the `n` users with the highest total winnings,
highest first; `limit` defaults to 10 and must be between 1 and 100. It reads Redis only.

```bash
curl -s 'localhost:8082/leaderboard?limit=5'
# [{"rank":1,"userId":"4ef69c7e-62bc-4815-9015-92d6a8b80f99","totalWinnings":55.50}]
curl -si 'localhost:8082/leaderboard?limit=0'
# HTTP/1.1 400
# {"title":"Invalid request","status":400,…,"errors":[{"field":"limit","message":"must be greater than or equal to 1"}]}
```

`503` means Redis is down. Lost bets do not count.

### Settlement behind the scenes

settlement-service consumes `bet.accepted` into its own copy of each accepted bet and
`match.events` (`FINISHED` only, group `settlement-service`). For each finished match it stores the
result and, in one `settlement_db` transaction per match, a row in `settlements` and a `bet.settled`
record in its outbox for every bet; its relay publishes them keyed by `betId`. A bet accepted after
its match finished is settled as soon as it arrives. wallet-service and bet-service each consume
`bet.settled` in their own group.

```bash
docker compose exec postgres psql -U settlement -d settlement_db -c 'SELECT match_id, result, finished_at FROM matches ORDER BY finished_at DESC NULLS LAST LIMIT 3'
docker compose exec postgres psql -U settlement -d settlement_db -c 'SELECT bet_id, selection, stake, odds FROM accepted_bets ORDER BY accepted_at DESC LIMIT 5'
docker compose exec postgres psql -U settlement -d settlement_db -c 'SELECT bet_id, outcome, payout, settled_at FROM settlements ORDER BY settled_at DESC LIMIT 5'
docker compose exec postgres psql -U settlement -d settlement_db -c 'SELECT topic, message_key, status FROM outbox ORDER BY created_at DESC LIMIT 5'
docker compose exec postgres psql -U wallet -d wallet_db -c "SELECT type, amount, bet_id FROM transactions WHERE type IN ('PAYOUT','SETTLEMENT_LOSS') ORDER BY created_at DESC LIMIT 5"
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic bet.settled --from-beginning --property print.key=true --timeout-ms 5000   # key = betId
docker compose exec redis redis-cli ZREVRANGE leaderboard 0 4 WITHSCORES   # scores in cents: 5550 = 55.50
docker compose exec redis redis-cli SCARD leaderboard:counted             # won bets counted so far
```

`settlements` is append-only (a trigger refuses `UPDATE` and `DELETE`), and the wallet ledger
allows one `PAYOUT` or `SETTLEMENT_LOSS` row per bet. In Kafka UI (<http://localhost:8080>) the new
topic is `bet.settled`.

### Settlement and leaderboard settings

| Service | Property | Default | Meaning |
|---|---|---|---|
| bet-service | `betstream.leaderboard.key` | `leaderboard` | Redis sorted set of total winnings in cents; counted bet ids in `<key>:counted` |
| settlement-service | `betstream.outbox.*` | as wallet-service | outbox relay, see [wallet-service settings](#wallet-service-settings) |

## Demo UI

`frontend/` is a small React + TypeScript app (Vite, plain CSS, no state or UI libraries). In
Compose it is built into static files and served by Nginx on <http://localhost:3000>. Nginx also
proxies the APIs under the same origin, so the browser needs no CORS:

| Path | Goes to |
|---|---|
| `/api/bet/**` | bet-service (`/api/bet/matches` → `bet-service:8082/matches`); `/api/bet/bets/stream` unbuffered for SSE |
| `/api/wallet/**` | wallet-service (`/api/wallet/wallets/{id}` → `wallet-service:8083/wallets/{id}`) |
| anything else | the UI (`/admin` too: the app picks the view from the path) |

**Client view (`/`).** *New user* creates a random UUID; users are kept in this browser's
`localStorage`, as there is no login (`X-User-Id`). Deposit, then click a price in the match list
and place a bet. The slip handles the API's refusals: if the odds moved, it offers to bet at the
new price (`409 ODDS_CHANGED`); it also explains `MATCH_FINISHED`, `429` and `503`. *My bets* follow
`GET /bets/stream?userId=…` live: `PENDING` → `ACCEPTED` (the stake shows up as reserved) → `WON` /
`LOST` when the match finishes, which takes about 2.5 minutes with the default simulation. Odds are
polled every 2 s, and the leaderboard every 10 s.

**Admin / X-Ray view (`/admin`).**
- *Wallets:* all wallets with their balances. Click one to see its ledger (`DEPOSIT`, `RESERVE`, `PAYOUT`, `SETTLEMENT_LOSS`) and its bets.
- *Outboxes:* the outboxes of bet-service and wallet-service. `PENDING` rows are highlighted; click *event* to see the payload. Stop the relay or Kafka (`docker compose stop kafka`) and watch the records stay `PENDING`, then go out as soon as Kafka is back.
- *Live bet events:* a log of every bet status change in the system.

Matches of an earlier odds-feed run stay unfinished in the catalog forever (odds-feed keeps matches
in memory, see [odds-feed](#odds-feed-the-simulator)). A bet on one of them is accepted but never
settled, so bet on matches that kicked off recently (their kickoff shows a time, not a date).

The Admin view reads three endpoints added for it. They are read-only and **unauthenticated, for
local demo use only**:

| Endpoint | Responses |
|---|---|
| `GET /admin/outbox?status=&limit=` (bet-service and wallet-service) | `200`: outbox records newest first (`id`, `aggregateId`, `topic`, `messageKey`, `status`, `createdAt`, `sentAt`, `payload`); `status` `PENDING`/`SENT` filters; `limit` 1–500, default 50; `400` otherwise |
| `GET /admin/wallets?limit=` (wallet-service) | `200`: all wallets newest first (`userId`, `available`, `reserved`, `createdAt`); `limit` 1–500, default 100 |
| `GET /wallets/{userId}/transactions?limit=` (wallet-service) | `200`: the wallet's ledger newest first (`id`, `type`, `amount`, `betId`, `createdAt`); `limit` 1–500, default 100; `404` if the user has no wallet |

### Running the stack

```bash
docker compose up -d --build --wait            # everything; --build picks up code changes
docker compose up -d --build bet-service       # rebuild and restart one service after a change
docker compose stop bet-service                # free port 8082 to run bet-service from the IDE instead
docker compose logs -f bet-service settlement-service
```

Each service is built from the root `Dockerfile` (`--build-arg MODULE=<service>`, tests skipped;
`./mvnw verify` runs them). Inside Compose the services use `kafka:29092`, `postgres` and `redis`.
On the host they keep their usual ports, so Swagger UI stays at
`http://localhost:<port>/swagger-ui.html`.

### Working on the UI

With the services running (in Compose or on the host), start the Vite dev server. It reloads on
every save and proxies `/api/bet` and `/api/wallet` to `localhost:8082` and `localhost:8083`
(override with `BET_API` / `WALLET_API`):

```bash
cd frontend
npm ci
npm run dev        # http://localhost:5173
npm run build      # type check + production build into frontend/dist
```

## Design decisions

- **Redis unavailable → bets are refused (`503`).** Placing a bet needs Redis three times: the rate
  limit, the idempotency key and the current odds. Without it bet-service could guarantee neither
  "no duplicate bet" nor "the price the user saw", and odds are not stored anywhere else, so it
  refuses bets instead of accepting them unchecked. `GET /matches/{id}/odds` answers `503` too; reading
  bets and the match list (PostgreSQL) keeps working. Both answer within the 2 s Redis timeout with
  `Retry-After: 1`. Why no fallback to the last odds in PostgreSQL:
  [docs/DESIGN_DECISIONS.md](docs/DESIGN_DECISIONS.md#1-redis-unavailable-fail-closed-503-no-database-fallback).
- **Transactional outbox for `bet.placed`.** The bet and its event are written in one PostgreSQL
  transaction, and a relay publishes the event afterwards. A bet is therefore never stored without
  its event (or the other way round), even if Kafka is down or the service crashes between the two
  steps. Delivery is at-least-once: after a crash between Kafka's acknowledgement and the database
  commit, an event can be published twice, with the same `eventId`, which consumers use to drop the
  copy. Several bet-service instances can run: `SELECT … FOR UPDATE SKIP LOCKED` gives each record
  to one relay at a time.
- **Deterministic `betId`.** The bet id is derived from the idempotency key (a name-based UUID of
  `bet:` + key). If Redis loses a key (expired claim after a crash, Redis restarted without
  persistence), a retry still cannot create a second bet: its insert hits the primary key of
  `bets`, and bet-service replays the stored bet instead.
- **Choreography saga for bet acceptance.** bet-service and wallet-service never call each other:
  each reacts to the other's events (`bet.placed` → `wallet.funds-reserved`/`-rejected` →
  `bet.accepted`), and each step writes its state change and its next event in one local
  transaction (outbox). There is no distributed transaction and no orchestrator; a bet is `PENDING`
  until the wallet has answered, and a service that is down simply catches up from Kafka. A bet
  leaves `PENDING` only once: a repeated outcome changes nothing and a contradicting one is logged
  and ignored.
- **Append-only ledger.** Every balance change is a row in `wallet_db.transactions` (`DEPOSIT`,
  `RESERVE`, `PAYOUT`, `SETTLEMENT_LOSS`) written in the same transaction as the balance itself, which carries a `version` for
  optimistic locking. Rows are never updated or deleted (a trigger enforces it), so the balance can
  always be explained, and the unique index on `RESERVE` per bet makes a redelivered `bet.placed`
  reserve nothing twice.
- **Payouts are cut to the cent, never rounded up.** `payout = stake × odds` truncated to 2 decimals
  (`RoundingMode.DOWN`): the house never pays a fraction of a cent it did not owe. With stakes and odds
  at 2 decimals the exact product has at most 4, so at most 0.0099 is dropped.
- **A per-match lock against the reorder race.** `bet.accepted` (keyed by match) and `FINISHED`
  (on `match.events`) arrive on different topics, so a bet can be accepted while its match is being
  settled. Both paths first lock the match's row in `settlement_db.matches`
  (`INSERT … ON CONFLICT DO NOTHING`, then `SELECT … FOR UPDATE`): a bet that arrives after the
  result is settled at once, and one that arrives before it is found by the settlement. No bet is
  missed or settled twice.
- **The stake comes from the wallet's own ledger.** `bet.settled` carries the payout but not the
  stake. wallet-service releases the amount of the bet's own `RESERVE` row, so the released stake
  always matches what was reserved, and a bet without a reservation goes to `bet.settled.DLT`.
- **One `PAYOUT` row per won bet.** A `PAYOUT` row records the payout added to `available`; the same
  change releases the stake from `reserved`, which the bet's `RESERVE` row already explains. A
  lost bet gets a `SETTLEMENT_LOSS` row with the stake. A unique index allows one of the two per bet.
- **The leaderboard counts cents, each bet once.** Scores are integer cents (a Redis score is a
  double, and summing 105.10 as doubles drifts). A Lua script adds a bet's payout only if its id is
  new in `leaderboard:counted`, atomically, so redelivery never double-counts. bet-service calls it
  after the bet's status is committed, both on a change and on a repeat: if Redis failed the first
  time, the retried event still counts the win. During a long Redis outage the retries run out and
  the win is not counted; the leaderboard is derived data, and the event waits on `bet.settled.DLT`
  for a replay.
- **Fault tolerance (Stage 6).** Every consumer records each event's `eventId` in its database's
  `processed_events` in the same transaction as the change it causes, so a redelivered event changes
  nothing. Failing events are retried with exponential backoff and then sent to `<topic>.DLT`. Wallet
  conflicts are retried with jittered backoff. A Testcontainers suite covers duplicates, parallel
  bets, a Kafka outage, poison pills and a Redis outage. Details:
  [docs/DESIGN_DECISIONS.md](docs/DESIGN_DECISIONS.md).

## Observability

`docker compose up -d --build --wait` also starts the observability services. Grafana opens without a login.

| Service | From the host | What for |
|---|---|---|
| Grafana | <http://localhost:3030> | the **BetStream** dashboard (*Dashboards → BetStream*) and trace search (*Explore → Tempo*) |
| Prometheus | <http://localhost:9090> | metrics, scraped every 10 s from each service's `/actuator/prometheus` |
| Tempo | <http://localhost:3200> | trace store and its query API (`/api/traces/<traceId>`) |
| OpenTelemetry Collector | `localhost:4317` (gRPC), `localhost:4318` (HTTP) | receives the services' spans and forwards them to Tempo |

The dashboard shows bets placed per second, accepted vs rejected bets, time to a bet's decision,
Kafka consumer lag, dead-lettered messages, pending outbox records and HTTP p95 latency. It is
provisioned from `infra/grafana/dashboards/betstream.json`. Edit that file, not the dashboard in
Grafana: changes made in Grafana are not saved.

Each bet is one trace: `POST /bets` → `bet.placed` → wallet-service → `wallet.funds-reserved` →
`bet.accepted` → settlement-service. The trace context travels in Kafka headers and through each
service's outbox table. Log lines carry `[traceId-spanId]`, and a trace id can be searched in
*Explore → Tempo*.

```bash
./scripts/smoke-observability.sh   # needs the full stack running: checks scraping, Grafana, and one bet's trace
```

The smoke script places one bet with a known trace id. It checks that Prometheus scrapes all four
services, that Grafana's datasources and dashboard are present, and that the bet's trace reaches
Tempo with spans from bet-service, wallet-service and settlement-service. It prints the trace id and
exits non-zero if any check fails.

A service run from the IDE sends spans to `localhost:4318`. To see them, start the collector and
Tempo with `docker compose up -d otel-collector tempo`. Prometheus scrapes only the containers.
The ports can be overridden in `.env` (`GRAFANA_PORT`, `PROMETHEUS_PORT`, `TEMPO_PORT`,
`OTEL_GRPC_PORT`, `OTEL_HTTP_PORT`).

## Local infrastructure

`docker-compose.yml` starts the application (see [Demo UI](#demo-ui)) and this infrastructure:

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
docker compose up -d --wait kafka postgres redis kafka-ui   # infrastructure only, wait until healthy
docker compose up -d --build --wait   # everything, including the services and the UI
docker compose ps                     # status
docker compose logs -f kafka          # logs of one service
docker compose down                   # stop, keep data
docker compose down -v                # stop and delete all data
```

### Smoke check

`./scripts/smoke-infra.sh` starts the infrastructure services if needed (never the application
containers, so nothing is built) and checks, printing PASS/FAIL for each:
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
docker-compose.yml           local stack: infrastructure, services, UI
Dockerfile                   image of any Spring Boot service (--build-arg MODULE=<service>)
frontend/                    React UI (Vite) + Nginx config and image
.env.example                 overridable settings
infra/postgres/init/         creates the per-service databases and roles
infra/otel-collector/, infra/tempo/, infra/prometheus/
                             observability service configuration
infra/grafana/               Grafana datasources, dashboard provider and the BetStream dashboard
scripts/verify.sh            local equivalent of CI
scripts/check-observability.sh  validates dashboard JSON and Prometheus config (run by verify.sh)
scripts/smoke-infra.sh       end-to-end check of the local infrastructure
scripts/smoke-observability.sh  end-to-end check of metrics and tracing on the running stack
docs/ARCHITECTURE.md         blueprint and roadmap
openspec/                    specs, changes and project rules (openspec/CLAUDE.md)
```
