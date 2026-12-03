# Proposal

## Why

Implements **Stage 7 (Observability: OTel, Tempo, Grafana)** of `docs/ARCHITECTURE.md`. The system now places, reserves, accepts and settles bets across four services, Kafka and three outboxes, but nothing shows *where* a bet is or *how* the system behaves: each service only exposes `/actuator/health`. The blueprint's quality goals (§8) require "a trace of one bet through all services in Tempo" and "a Grafana dashboard: bets/s, consumer lag, rejections, DLT". Without trace context crossing the transactional outbox, every hop through `bet.placed`, `wallet.funds-*` and `bet.accepted` would start a new, disconnected trace, so the outbox is the critical part of this change.

## What Changes

- **Local stack**: `docker-compose.yml` gains `otel-collector` (OTLP in, traces to Tempo), `tempo`, `prometheus` (scrapes each service's `/actuator/prometheus`) and `grafana` with Prometheus and Tempo datasources and a **BetStream** dashboard provisioned from files in `infra/`. Grafana, Prometheus and Tempo are reachable from the host on overridable ports.
- **Tracing in all four services** (`odds-feed`, `bet-service`, `wallet-service`, `settlement-service`): Micrometer Tracing with the OpenTelemetry bridge and OTLP exporter, 100 % sampling locally; W3C `traceparent` propagated over HTTP and Kafka (producer and listener observation); `traceId`/`spanId` in every log line.
- **Trace context through the outbox**: each `outbox` table gets a nullable `trace_context` column (Flyway migration in bet, wallet and settlement services). Writing an outbox record stores the current W3C context; the relay restores it as the parent of a per-record publish span, so the Kafka message carries a `traceparent` continuing the original trace. One bet yields one connected trace: `POST /bets` → bet-service → `bet.placed` → wallet-service → `wallet.funds-reserved` → bet-service → `bet.accepted` → settlement-service.
- **Metrics**: `/actuator/prometheus` exposed on every service with an `application` tag and HTTP latency histograms. New business and Kafka metrics: bets placed, bets accepted, bets rejected (by reason), bet decision latency, dead-lettered messages (by original topic), pending outbox records; Kafka consumer lag from the Kafka client metrics.
- **Dashboard as code**: panels for bets/s, accepted vs rejected rate, consumer lag, DLT count, outbox pending and HTTP p95 latency per service.
- **Verification**: integration tests asserting the custom metrics on `/actuator/prometheus` and the trace context crossing HTTP → outbox → Kafka; `verify.sh` additionally validates the Prometheus config and the dashboard JSON; a manual `scripts/smoke-observability.sh` asserts one connected trace in Tempo on the running stack.
- No event contract in `common-events` changes: trace context travels in Kafka headers, not in payloads.

**Out of scope**: k6 load scripts, `/chaos` endpoint, README final polish (Stage 8). Loki/log shipping is deferred (logs carry trace ids, which is enough to correlate locally); see design.

## Capabilities

### New Capabilities
- `distributed-tracing`: trace export from every service, W3C context propagation across HTTP and Kafka, one connected trace per bet saga, log correlation.
- `service-metrics`: the Prometheus endpoint on every service and the business and Kafka metrics it must expose (names, tags, semantics).
- `observability-stack`: the collector, Tempo, Prometheus and Grafana in the local stack, provisioned datasources and the BetStream dashboard.

### Modified Capabilities
- `outbox-relay`: outbox records carry the trace context of the transaction that wrote them, and the relay publishes each record as a continuation of that trace.
- `local-environment`: the one-command stack also starts the observability services; their host ports are fixed and overridable.
- `ci-pipeline`: the verification script also validates the observability configuration (Prometheus config, dashboard JSON).

## Impact

- **Dependencies** (service poms): `micrometer-registry-prometheus`, `micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp` (versions managed by Spring Boot 3.5); test: `micrometer-tracing-test` where useful.
- **Code**: outbox entities, outbox writers (`JpaPlacedBets`, `OutboxAcceptedBets`, `OutboxFundsOutcomes`, `OutboxSettlementAnnouncements`) and the three `OutboxRelay`s; the three `KafkaConsumerConfig` dead-letter recoverers; `PlaceBetService` and `RecordFundsOutcomeService` via a new metrics out-port; `application.yml` of all four services.
- **Database**: one additive, nullable column per `outbox` table (bet_db V6, wallet_db V4, settlement_db V3). Existing rows keep `NULL` and are published as before.
- **Infra**: new files under `infra/otel-collector/`, `infra/tempo/`, `infra/prometheus/`, `infra/grafana/`; new Compose services and `.env.example` entries; `scripts/verify.sh` and a new `scripts/smoke-observability.sh`.
- **Runtime**: services export spans to `otel-collector` in Compose and to `localhost:4318` when run from the IDE; an unreachable collector only drops spans and never affects requests.
