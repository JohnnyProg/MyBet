# Tasks

## 1. bet-service: outbox inspection

- [x] 1.1 Add the application-level `OutboxState` (`PENDING`, `SENT`) and the `OutboxRecordView` record, the `OutboxRecords` outbound port, the `InspectOutbox` inbound port and `InspectOutboxService` (design D2), and wire them in the application config. Verify with `InspectOutboxServiceTest` (it delegates the status filter and limit) and confirm that `ArchitectureTest` still passes.
- [x] 1.2 Add `JpaOutboxRecords`, with newest-first paged queries on `SpringDataOutboxRepository` (optionally filtered by status) running in a read-only transaction. Verify with a new `OutboxRecordsPersistenceIT`: newest first, `limit` respected, status filter, and `sentAt` null for `PENDING`.
- [x] 1.3 Add `AdminOutboxController` `GET /admin/outbox` and `OutboxRecordResponse`, under the `Admin` OpenAPI tag, with a description saying the endpoint is unauthenticated and meant for local demo use only. Verify with `AdminOutboxControllerTest` (`@WebMvcTest`): JSON field names, default `limit` 50, explicit `limit` and `status` passed to the port, and 400 problem details for `limit=0`, `limit=501` and `status=FOO`. Add the 400 mapping to `ApiExceptionHandler` only if the test shows it is missing. Then run `./mvnw -pl bet-service -am verify`.

## 2. wallet-service: ledger, wallet list and outbox

- [x] 2.1 Add `Ledger.entriesOf(walletId, limit)` (newest first) to the port and `JpaLedger`, and add the `GetLedger` port and `GetLedgerService` (missing wallet → `WalletNotFoundException`). Verify with `GetLedgerServiceTest`, plus a persistence IT case showing `RESERVE` before `DEPOSIT` with the limit applied.
- [x] 2.2 Add `GET /wallets/{userId}/transactions` to `WalletController`, with a `LedgerEntryResponse` record (`id`, `type`, `amount` at scale 2, `betId` null for deposits, `createdAt`) and `limit` 1–500 defaulting to 100. Verify with new `WalletControllerTest` cases: 200 shape, 404 for an unknown wallet, 400 for a non-UUID id and for `limit=0`.
- [x] 2.3 Add the `WalletSummary` read model, the `WalletDirectory` outbound port with its JPA adapter (newest first by `created_at`), the `ListWallets` port and service, and `AdminWalletsController` `GET /admin/wallets` (`Admin` tag, `limit` 1–500 defaulting to 100). Verify with a persistence IT (order, limit, empty list) and `AdminWalletsControllerTest` (shape, empty array, 400 for `limit=501`).
- [x] 2.4 Add outbox inspection to wallet-service, mirroring group 1: `OutboxState`, `OutboxRecordView`, `OutboxRecords`, `InspectOutbox`, `JpaOutboxRecords`, and `AdminOutboxController` with `OutboxRecordResponse`. Verify with a persistence IT case (order, limit, status filter) and `AdminOutboxControllerTest` (same cases as 1.3). Then run `./mvnw -pl wallet-service -am verify`.

## 3. Containerized services

- [x] 3.1 Add the root `.dockerignore` and the parametrised multi-stage `Dockerfile` (design D4): a BuildKit `~/.m2` cache mount, `-DskipTests`, and a runtime image on the JRE with `curl` available for the health check. Verify that `docker build --build-arg MODULE=bet-service -t betstream/bet-service .` succeeds, and that `docker run --rm --entrypoint curl betstream/bet-service --version` works.
- [x] 3.2 Add `odds-feed`, `bet-service`, `wallet-service` and `settlement-service` to `docker-compose.yml` (design D5): build args, container environment (`kafka:29092`, `postgres`, `redis`, per-service DB role and password variables), `depends_on` with `service_healthy`, actuator health checks, and overridable host ports. Add the new port variables to `.env.example`. Verify that `docker compose config --quiet` passes, that `docker compose up -d --build --wait kafka postgres redis odds-feed bet-service wallet-service settlement-service` reports all of them healthy, and that `curl localhost:8082/matches` returns the simulated matches.
- [x] 3.3 Change `scripts/smoke-infra.sh` to start only `kafka postgres redis kafka-ui`, and update its header comment. Verify that `./scripts/smoke-infra.sh` passes, and that `docker compose ps` while it runs shows no application container.

## 4. Frontend scaffold and API layer

- [x] 4.1 Create `frontend/` with Vite + React + TypeScript (`package.json`, `tsconfig*.json`, `vite.config.ts` with the `/api/bet` → `:8082` and `/api/wallet` → `:8083` dev proxy that strips the prefix, `index.html`, `src/main.tsx`, `src/App.tsx` with path-based view selection and nav links, `src/styles.css`), and add `frontend/node_modules` and `frontend/dist` to `.gitignore`. Verify that `npm ci && npm run build` passes and that `npm run dev` serves both `/` and `/admin` as placeholder views.
- [x] 4.2 Add `src/types.ts` (mirrors of the JSON responses), `src/api.ts` (typed fetch wrappers for every endpoint in design Context and D3, an `ApiError` parsed from problem details, and an idempotency-key helper with an insecure-origin fallback), `src/hooks.ts` (`usePolling` and `useEventSource`, which reports the connection state and fires a callback on open) and `src/users.ts` (users and the current user in `localStorage`), each with explanatory comments. Verify that `npm run build` passes with no type errors.

## 5. Client view

- [x] 5.1 Add the user picker and `WalletPanel`: balances polled every 2 s, the 404 "no wallet yet" state, and a deposit form with a fresh `Idempotency-Key`. Verify manually with `npm run dev` against host-run services (or the Compose stack): create a user, deposit 100 and see available 100.00, then reload and see that the user is still selected (web-ui "Client user selection" and "Client wallet and deposit").
- [x] 5.2 Add `MatchList`: matches polled every 5 s and odds every 2 s for matches that are not finished; FINISHED matches show their result and cannot be bet on. Add `BetSlip`: the stake, `expectedOdds` set to the displayed price, and messages for 409 `ODDS_CHANGED` (with a retry at the new price), `MATCH_FINISHED`, 429 and 503. Verify manually that the odds change on screen and that a bet is placed (web-ui "Matches with live odds" and "Placing a bet"). Check the `ODDS_CHANGED` path by betting on a price that has just changed.
- [x] 5.3 Add `BetList` (an initial load, then merge of `bet-status` events from `/bets/stream?userId=…`, and a reload whenever the stream opens) and `Leaderboard` (polled every 10 s, with the current user highlighted). Verify manually that a bet goes PENDING → ACCEPTED without a reload and then WON or LOST after its match finishes, and that a winner appears on the leaderboard (web-ui "Client bets update live" and "Leaderboard shown"). Then run `npm run build`.

## 6. Admin / X-Ray view

- [x] 6.1 Add the wallets table (`GET /admin/wallets`, every 5 s). Selecting a wallet shows `LedgerTable` (`GET /wallets/{id}/transactions`) and that user's bets. Verify manually that after a deposit and a bet the ledger shows `RESERVE` above `DEPOSIT` (web-ui "Admin wallets overview").
- [x] 6.2 Add two `OutboxTable` panels, for bet-service and wallet-service (every 2 s, PENDING rows highlighted, expandable payload), and an `EventLog` on `/bets/stream` with no user filter (newest first, capped at 200, with a connected/disconnected indicator). Verify manually: a placed bet shows a `bet.placed` row turning SENT and a PENDING → ACCEPTED pair in the log; stopping bet-service shows the log as disconnected, and it reconnects after a restart (web-ui "Admin outbox inspection" and "Admin live event log"). Then run `npm run build`.

## 7. Frontend container and proxy

- [x] 7.1 Add `frontend/Dockerfile` (`node:22-alpine` with `npm ci && npm run build`, then `nginx:alpine`) and `frontend/nginx.conf` (design D7: unbuffered SSE location, prefix-stripping proxies, SPA fallback). Add the `frontend` service to `docker-compose.yml` (port `${FRONTEND_PORT:-3000}`, `depends_on` bet-service and wallet-service healthy, `wget` health check) and `FRONTEND_PORT` to `.env.example`. Verify that `docker compose config --quiet` passes, that `curl localhost:3000/admin` returns `index.html`, that `curl localhost:3000/api/bet/matches` returns JSON, and that `curl -N localhost:3000/api/bet/bets/stream` prints events as soon as a bet is placed.

## 8. Documentation

- [x] 8.1 Update `README.md`: status (Stage 5b), the `frontend` module and ports in the module table, the full-stack quick start (`docker compose up -d --build --wait` → `http://localhost:3000`, `/admin`), the infra-only workflow for running services from the IDE (including `docker compose stop <svc>`), frontend development (`npm run dev`), and the note that `/admin/**` is unauthenticated. Verify that every command in the new sections runs as written.

## 9. Full-stack verification

- [x] 9.1 Run `./scripts/verify.sh` (compose validation and `./mvnw verify`) and `cd frontend && npm ci && npm run build`. Both must pass.
- [x] 9.2 Manual end-to-end check on a clean stack (`docker compose down -v && docker compose up -d --build --wait`), with every container reported healthy. In the Client view: create a user, deposit 100, and bet 10 on a match that has not started. Watch the bet go PENDING → ACCEPTED → WON or LOST without a reload, with the balance and leaderboard updating. In the Admin view: check the ledger entries, the outbox rows (bet-service and wallet-service) turning SENT, and the live event log. Record the result in the change notes.

### Verification notes (2026-12-03)

- `./scripts/verify.sh`: BUILD SUCCESS. `npm ci && npm run build` (in `node:22-alpine`): clean.
- Clean stack: a separate Compose project (`-p betstream-clean`, shifted ports) was used, so the developer's own `docker compose down -v` data was left alone. `up -d --build --wait` took about 3.3 min from empty volumes, and all 8 services were healthy plus kafka-ui running.
- A headless Chromium walk-through (Playwright) passed against Nginx on both the clean stack and the dev stack:
  - create a user (no-wallet state), deposit 100, reload keeps the user;
  - `/admin` loaded directly, with live odds shown;
  - the `ODDS_CHANGED` retry was offered and the `429` message was shown;
  - bet PENDING → ACCEPTED live, with reserved 10.00;
  - the admin log showed PENDING and ACCEPTED, the ledger showed RESERVE above DEPOSIT, and both outboxes showed records as SENT;
  - the bet settled (LOST, payout 0.00) live without a reload.
- SSE through Nginx: an event arrived 0.2 s after `POST /bets`.
- The Admin stream showed "disconnected" while bet-service was stopped and reconnected by itself after the restart. This needed a manual reopen in `useEventSource`: an HTTP error closes an `EventSource` for good.
- Not seen in the UI runs: a WON bet appearing on the leaderboard (all three runs happened to be LOST). The leaderboard rendering and highlighting were seen with existing data.
- Findings during implementation:
  - the runtime image is the JDK one, because the Temurin JRE lacks `jdk.random`, which odds-feed needs (design D4 updated);
  - matches from earlier odds-feed runs never finish, so the UI shows their date and the README says to bet on recent matches.

## Workflow follow-up

- Archive the change once the review is done (`/openspec-archive-change`).
