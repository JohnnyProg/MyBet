# Design

## Context

- See `proposal.md` (Why) for the motivation.
- `docker-compose.yml` runs only infrastructure. The four Spring Boot services run on the host (ports 8081–8084) through `./mvnw spring-boot:run`, and none of them has a Dockerfile.
- `scripts/smoke-infra.sh` and the `local-environment` spec assume that `docker compose up -d --wait` starts infrastructure only.
- Every setting a service needs to run in a container already has an environment override: `SPRING_DATASOURCE_*`, `SPRING_KAFKA_BOOTSTRAP_SERVERS`, `SPRING_DATA_REDIS_HOST`. Kafka already advertises an internal listener at `kafka:29092`.
- The UI needs these existing endpoints: `GET /matches`, `GET /matches/{id}/odds`, `POST /bets` (headers `X-User-Id` and `Idempotency-Key`), `GET /bets/{id}`, `GET /users/{id}/bets`, `GET /bets/stream[?userId]` (SSE, event name `bet-status`, data = `BetResponse`), `GET /leaderboard`, `GET /wallets/{userId}` and `POST /wallets/{userId}/deposits`.
- Missing for the X-Ray view: the wallet ledger, the outbox tables and a list of wallets. The data exists in `wallet_db` (`transactions`, `wallets`, `outbox`) and `bet_db` (`outbox`), but no port exposes it.
- The user asked for new backend endpoints **only where strictly necessary**. They chose **containerizing all services** so the stack starts with one `docker compose up`.

## Goals / Non-Goals

**Goals:**
- The whole system (infrastructure, 4 services, UI) starts with `docker compose up -d --wait` and is playable at `http://localhost:3000`.
- Frontend code a Java developer can read in one sitting: a handful of files, no framework beyond React, comments explaining *why*.
- The backend additions follow the existing hexagonal style (inbound port → application service → outbound port → JPA adapter) and the existing controller conventions (problem details, springdoc annotations).

**Non-Goals:**
- Production hardening of the images (non-root users, distroless images, image scanning) and of Nginx (TLS, gzip tuning, cache headers beyond the basics).
- Pagination cursors. A `limit` is enough for a demo.
- Pushing odds over SSE. The UI polls the existing odds endpoint.
- Changing any Kafka contract or anything in `common-events`.

## Decisions

### D1. No changes to `common-events`

The new endpoints are HTTP read models, local to each service. No event payload, topic or key changes. Following the project's DTO convention, the JSON shapes are records in each service's `adapters.inbound.web` package. They are not shared between services, so the two `OutboxRecordResponse` records are duplicated on purpose, the same way each service already has its own `OutboxEntity`.

### D2. bet-service: outbox inspection

| Layer | Addition |
|---|---|
| `application.port.in` | `InspectOutbox`, with `List<OutboxRecordView> recent(Optional<OutboxState> status, int limit)` |
| `application.port.out` | `OutboxRecords` read port: `List<OutboxRecordView> findRecent(Optional<OutboxState>, int limit)` |
| `application` | `InspectOutboxService` (plain delegation, plus limit bounds as a guard) |
| `adapters.outbound.persistence` | `JpaOutboxRecords`, using new derived/paged queries on `SpringDataOutboxRepository` (`ORDER BY created_at DESC`, `PageRequest.of(0, limit)`) |
| `adapters.inbound.web` | `AdminOutboxController` `GET /admin/outbox` with `@Min(1) @Max(500) limit=50` and an optional `status` enum; `OutboxRecordResponse` |

- `OutboxRecordView` and `OutboxState` (`PENDING`, `SENT`) are application-level records/enums. The persistence `OutboxStatus` enum stays an adapter detail, and the adapter maps between them.
- Reads run in a read-only transaction (`@Transactional(readOnly = true)` on the adapter method). This meets "inspection never changes state" and keeps the reads off the relay's row locks: a plain `SELECT` under MVCC does not block `FOR UPDATE SKIP LOCKED`.
- *Alternative rejected:* Spring Data REST or exposing `OutboxEntity` directly. That would put JPA entities on the web layer and break the hexagonal rule that ArchUnit enforces.

### D3. wallet-service: ledger, wallet list and outbox

- **Ledger:**
  - New method `List<LedgerEntry> entriesOf(UUID walletId, int limit)` on the existing `Ledger` port, newest first. It reuses the domain `LedgerEntry`, which already has id, type, amount, bet id and time.
  - Inbound port `GetLedger`; `GetLedgerService` first checks that the wallet exists (`Wallets.find` → `WalletNotFoundException` → the existing 404 mapping), then reads the entries.
  - Endpoint: `GET /wallets/{userId}/transactions`, added to `WalletController` because it is the same resource family.
- **Wallet list:**
  - New read port `WalletDirectory.findRecent(int limit)`, which returns `WalletSummary(userId, available, reserved, createdAt)`. The domain `Wallet` does not carry `createdAt`, and the list is a read model, so a separate port is used instead of widening `Wallets` (which exists for the write path).
  - Inbound port `ListWallets`, served by `ListWalletsService`.
  - Endpoint: `AdminWalletsController` `GET /admin/wallets`.
- **Outbox:** a copy of D2 inside wallet-service (`InspectOutbox`, `OutboxRecords`, `JpaOutboxRecords`, `AdminOutboxController`).
- Bad `limit` or `status` values are rejected by bean validation with `@Validated` on the controllers, and the existing `ApiExceptionHandler` turns them into 400 problem details. Each implementation task checks that `HandlerMethodValidationException` / `MethodArgumentTypeMismatchException` already map to 400 and adds the mapping if not.

### D4. One root `Dockerfile` for all four services

```dockerfile
# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk AS build
ARG MODULE
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY common-events common-events
COPY odds-feed odds-feed
...
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -pl ${MODULE} -am package -DskipTests
RUN cp ${MODULE}/target/${MODULE}-*.jar /app.jar   # (exact jar name checked in the task)

FROM eclipse-temurin:21-jdk            # not -jre: it lacks jdk.random (see below)
COPY --from=build /app.jar /app/app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
```

- Compose builds each service from the same file with `build: { context: ., args: { MODULE: bet-service } }`. The shared BuildKit cache mount for `~/.m2` means dependencies download once across the four builds.
- Tests are skipped in the image build because `./mvnw verify` and CI own testing; an image build that ran Testcontainers would need Docker-in-Docker.
- A `.dockerignore` excludes `**/target`, `frontend/node_modules`, `frontend/dist`, `.git` and `openspec`.
- **Runtime image:** the JDK image, not the JRE one. The Temurin JRE leaves out the `jdk.random` module, and odds-feed's `RandomGenerator.getDefault()` (`L32X64MixRandom`) fails without it. This was found when task 3.2 started the containers. A `jlink`-trimmed runtime would be smaller, but it is not worth the complexity for a local demo.
- **Health check:** `/actuator/health` (already exposed) is called with `curl -fs`, which the Temurin image already contains.
- The build stage installs `unzip`, because the Maven Wrapper needs it to verify the checksum of the Maven distribution.
- *Alternatives rejected:*
  - Spring Boot buildpacks (`spring-boot:build-image`): slow, need network access to Paketo, and are harder to read.
  - One Dockerfile per module: four near-identical files.

### D5. Compose layout

- New services `odds-feed`, `bet-service`, `wallet-service`, `settlement-service` and `frontend`, all in the default set so that `docker compose up` starts everything, as the user chose.
- **Environment:**
  - `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:29092`;
  - `SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/<svc>_db`, with the username set to the service role and the password taken from the existing `*_DB_PASSWORD` variables;
  - `SPRING_DATA_REDIS_HOST=redis` for bet-service and wallet-service.
- `depends_on` with `condition: service_healthy` on the infrastructure each service uses. `frontend` depends on bet-service and wallet-service being healthy, because Nginx resolves upstream names at startup.
- **Ports:** `${ODDS_FEED_PORT:-8081}`, `${BET_SERVICE_PORT:-8082}`, `${WALLET_SERVICE_PORT:-8083}`, `${SETTLEMENT_SERVICE_PORT:-8084}`, `${FRONTEND_PORT:-3000}`. All are added to `.env.example`.
- **Infrastructure only:** `docker compose up -d --wait kafka postgres redis kafka-ui`. `smoke-infra.sh` changes to exactly that command, so it never builds the Java images. The README documents both workflows. If the full stack is up, a developer who wants to run one service from the IDE stops its container first (`docker compose stop bet-service`); otherwise the ports clash.
- *Alternative rejected:* a Compose `profile` for the application services. It keeps `docker compose up` infra-only, which contradicts the user's choice of a single command for the whole system.

### D6. Frontend structure

```
frontend/
  package.json        react, react-dom; dev: vite, @vitejs/plugin-react, typescript, @types/react*
  vite.config.ts      dev proxy /api/bet -> :8082, /api/wallet -> :8083 (rewrite strips the prefix)
  index.html
  src/
    main.tsx          mounts <App/>
    App.tsx           header + nav; picks the view from window.location.pathname
    api.ts            typed fetch wrappers for every endpoint; ApiError carrying the problem-details body
    types.ts          TS mirrors of the JSON responses
    hooks.ts          usePolling(fn, ms) and useEventSource(url, onEvent) -> connection state
    users.ts          localStorage list of users and the current user
    views/ClientView.tsx
    views/AdminView.tsx
    components/       WalletPanel, MatchList, BetSlip, BetList, Leaderboard, OutboxTable, LedgerTable, EventLog
    styles.css        one stylesheet, CSS variables, no framework
  Dockerfile          node:22-alpine build -> nginx:alpine
  nginx.conf
```

- **Routing:**
  - There are only two views, so a router library is not worth it. `App` reads `location.pathname`, and the links are plain `<a href>` elements (a full reload is fine).
  - Nginx and the Vite dev server serve `index.html` for unknown paths: `try_files $uri /index.html`.
- **State:** `useState` plus two small hooks. Polling intervals match the spec bounds:
  - odds every 2 s, and only for matches that are not FINISHED (at most 5 requests per tick with the default simulation);
  - matches every 5 s;
  - wallet every 2 s;
  - leaderboard every 10 s;
  - the admin outbox panels every 2 s;
  - the admin wallet list every 5 s.
  - *Alternative rejected:* React Query or Redux. Both are explicitly excluded by the request, and they are not needed at this size.
- **Live bets:**
  - `EventSource('/api/bet/bets/stream?userId=…')` listens for `bet-status` and merges the event by `id` into the bet list.
  - When the stream opens (the first time and after every reconnect), the hook reloads `GET /users/{id}/bets`, because the server sends only changes made after connecting.
  - The Admin view opens a second stream without `userId`.
- **Idempotency keys:** `crypto.randomUUID()`, with a small `Math.random`-based fallback for insecure origins (`crypto.randomUUID` is undefined outside `localhost` / https). The fallback is fine because the keys only have to be unique, not secret.
- **Money:**
  - The API returns JSON numbers with 2 decimal places. The UI only displays them, with `toFixed(2)`, and sends stakes and amounts as user-typed numbers.
  - The UI does no arithmetic on money: balances, payouts and odds are always taken from the server.
- **Errors:** `api.ts` parses `application/problem+json` and exposes `status`, `reason`, `detail` and any extra fields such as `currentOdds`. `BetSlip` maps 409 `ODDS_CHANGED` / `MATCH_FINISHED`, 429 and 503 to messages, as in the spec.

### D7. Nginx

```nginx
server {
  listen 80;
  root /usr/share/nginx/html;

  location = /api/bet/bets/stream {          # SSE: never buffer, long reads
    proxy_pass http://bet-service:8082/bets/stream$is_args$args;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 1h;
    add_header X-Accel-Buffering no;
  }
  location /api/bet/    { proxy_pass http://bet-service:8082/; }     # trailing slash strips the prefix
  location /api/wallet/ { proxy_pass http://wallet-service:8083/; }
  location /            { try_files $uri /index.html; }
}
```

- `proxy_read_timeout 1h` is longer than bet-service's 30-minute stream timeout and its 15-second heartbeat, so Nginx never cuts an idle stream; the server closes it first and `EventSource` reconnects.
- **Container health check:** `wget -qO- http://localhost/` (BusyBox `wget` is part of `nginx:alpine`).

### D8. Tests

- **`@WebMvcTest` with mocked inbound ports:**
  - bet-service: `AdminOutboxControllerTest`;
  - wallet-service: `AdminOutboxControllerTest`, `AdminWalletsControllerTest`, and new cases in `WalletControllerTest`.
  - They cover the JSON shape, the default and explicit `limit`, the `status` filter, and 400 for `limit=0`, `limit=501` and `status=FOO`. The ledger endpoint also gets 404 for an unknown wallet and 400 for a non-UUID id.
- **Unit tests:** `GetLedgerService` (wallet missing → `WalletNotFoundException`; passes the limit) and `ListWalletsService` / `InspectOutboxService`, which only delegate.
- **Persistence ITs** (Testcontainers, extending the existing `*PersistenceIT` style):
  - newest-first order, limit and status filter for `JpaOutboxRecords` in both services;
  - `JpaLedger.entriesOf` and `JpaWalletDirectory`.
  - These catch query mistakes that MockMvc cannot.
- **Frontend:** `npm run build` (`tsc -b && vite build`) must pass. There are no frontend unit tests (see proposal, Out of scope).
- **Compose:** `docker compose config --quiet`, then a manual full-stack check (the final task): `docker compose up -d --build --wait`, then deposit, bet and watch the bet settle in the UI.

## Risks / Trade-offs

- [Unauthenticated `/admin/**` exposes payloads and balances] → Local demo only, the same as the `X-User-Id` trust model. The OpenAPI descriptions and the README say so. The ports are bound to the host's default interfaces, as the existing infrastructure ports already are.
- [`docker compose up` is now slow on first run (four Maven builds)] → The shared `~/.m2` cache mount and a shared layer for the source copy help. The infra-only command is documented for day-to-day backend work.
- [Port clashes between host-run services and containers] → The README explains `docker compose stop <svc>` before running a service from the IDE, and every port can be overridden.
- [Nginx fails to start if an upstream name does not resolve] → `depends_on: service_healthy` on bet-service and wallet-service.
- [Polling load: about 10 requests every 2 s per open tab] → Negligible for local use. The odds endpoint reads Redis only.
- [SSE through a proxy is easy to break with buffering] → A dedicated `location` with buffering off, and a manual check that a status change appears within 2 s (spec scenario).
- [Admin stream without `userId` sends every bet to every admin tab] → Intended: it is the X-Ray. The 200-event cap keeps the browser's memory bounded.

## Migration Plan

- Nothing to migrate: no schema or contract changes.
- Developers who used `docker compose up -d --wait` for infrastructure only switch to the explicit infra-only command (README, `smoke-infra.sh`).
- **Rollback:** remove the five application services from `docker-compose.yml`. The new endpoints are additive and harmless.
