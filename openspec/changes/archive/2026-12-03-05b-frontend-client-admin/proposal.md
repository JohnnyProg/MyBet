# Proposal

## Why

This is an intermediate **Stage 5b** of `docs/ARCHITECTURE.md`. It brings forward the optional React frontend from **Stage 8** ("Opcjonalnie prosty frontend w React") and the "one `docker compose up`" goal from section 2. After Stage 5 the whole bet lifecycle works, but only through curl, Swagger and Kafka UI. Nobody can easily *play* with the system or watch it: a bet goes PENDING → ACCEPTED → WON, the wallet ledger grows, outbox records go from PENDING to SENT. Stage 5b adds a small browser UI with two views: a **Client** view for playing and an **Admin / X-Ray** view for watching the internals. It also packages every service in Docker so the whole system starts with one command.

## What Changes

- **Containerized services:** one root `Dockerfile` with a multi-stage Maven build, parametrised by module, for `odds-feed`, `bet-service`, `wallet-service` and `settlement-service`. All four are added to `docker-compose.yml` and wired to `kafka:29092`, `postgres` and `redis` through the existing Spring environment overrides. They have health checks on `/actuator/health`.
- **`frontend/` module:** React + TypeScript + Vite with plain CSS. It uses no state-management, UI-kit or router libraries, and its code is small and commented.
  - **Client view (`/`):**
    - pick or create a user (UUIDs kept in `localStorage`);
    - see the balance (available / reserved) and deposit money;
    - browse matches with live odds and place a bet. The UI handles 409 `ODDS_CHANGED` (shows the new price and lets the user retry), 429 and 503;
    - see "my bets" update live over SSE;
    - see the leaderboard.
  - **Admin / X-Ray view (`/admin`):**
    - all wallets with their balances;
    - the selected user's ledger and bets;
    - the outbox tables of bet-service and wallet-service (PENDING / SENT, topic, key, payload);
    - a live log of every bet status change from `GET /bets/stream`.
- **Nginx frontend container:** a multi-stage build (Node build, then `nginx:alpine`) serves the static files with an SPA fallback. It reverse-proxies `/api/bet/**` → `bet-service:8082` and `/api/wallet/**` → `wallet-service:8083`, with SSE passed through unbuffered. The Vite dev server proxies the same paths to `localhost`, so the UI is always same-origin.
- **New read-only backend endpoints**, added only where the UI cannot get the data otherwise:
  - wallet-service `GET /wallets/{userId}/transactions`: the user's ledger, newest first.
  - wallet-service `GET /admin/wallets`: all wallets with balances, so the admin view can find users.
  - bet-service `GET /admin/outbox` and wallet-service `GET /admin/outbox`: recent outbox records, optionally filtered by status.
- **No CORS configuration** (deliberate deviation from the original request): the browser always talks to one origin (Nginx in Compose, the Vite proxy in dev), so CORS is not needed.
- **BREAKING (local workflow only):** `docker compose up -d --wait` now builds and starts the four services and the frontend as well as the infrastructure. Running a service on the host with `mvnw spring-boot:run` now means starting the infrastructure services only: `docker compose up -d --wait kafka postgres redis kafka-ui`. `scripts/smoke-infra.sh` is changed to start only those.
- **Tests:** MockMvc (`@WebMvcTest`) tests for the new endpoints, unit tests for the new application services, and Testcontainers tests for the new read queries. `npm run build` succeeds, and `docker compose config --quiet` validates.

**Out of scope:**
- Stage 6: `processed_events`, DLT, optimistic-locking retries.
- Stage 7: OTel, Tempo, Grafana.
- Stage 8: k6 and the `/chaos` controls. These can plug into `/admin` later.
- The settlement-service outbox in the X-Ray view: it is not proxied in this stage.
- Authentication on the `/admin/**` endpoints: this is a local demo, like the simplified `X-User-Id` authorization.
- Frontend unit tests.

## Capabilities

### New Capabilities
- `web-ui`: the browser frontend. It covers the Client and Admin views, how they use the backend APIs (REST polling and SSE), the Nginx container that serves them and proxies `/api/bet` and `/api/wallet`, and the matching Vite dev proxy.
- `system-inspection`: read-only operator endpoints that expose internal state for inspection. These are the outbox records of bet-service and wallet-service, and the list of all wallets.

### Modified Capabilities
- `wallet`: adds a requirement for reading a wallet's ledger (`GET /wallets/{userId}/transactions`).
- `local-environment`: the one-command stack now also builds and runs the four services and the frontend. Infrastructure-only start and the smoke check keep working when only the infrastructure services are named.

## Impact

- **New:**
  - `Dockerfile` (root) and `.dockerignore`;
  - `frontend/`: Vite app, `Dockerfile`, `nginx.conf`.
- **Changed:**
  - `docker-compose.yml`: five new services; new `FRONTEND_PORT` and service port variables in `.env.example`;
  - `scripts/smoke-infra.sh`: starts only the infrastructure services;
  - `README.md`: how to run, ports, and the infra-only workflow.
- **bet-service:** a new read port and adapter for outbox records, and `AdminOutboxController`.
- **wallet-service:**
  - new query methods on the `Ledger` and `Wallets` outbound ports, plus a new outbox read port;
  - new inbound ports and controllers for the ledger, the wallet list and the outbox.
- **common-events:** no changes. No Kafka contracts change; the new endpoints are HTTP-only and local to each service.
- **Dependencies:** Node 20+ (or newer) is needed only to develop the frontend outside Docker. Docker images: `eclipse-temurin:21-jdk`, `node:22-alpine`, `nginx:alpine`.
- **CI:** unchanged (`./scripts/verify.sh` still runs `docker compose config` and `./mvnw verify`). The frontend build is checked during implementation; adding it to CI is not part of this change.
