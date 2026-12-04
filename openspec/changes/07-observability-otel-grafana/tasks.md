# Tasks

> No `common-events` contract changes in this change (design D1): trace context travels in Kafka headers only.

## 1. Tracing and Prometheus baseline in all services

- [x] 1.1 Add `micrometer-registry-prometheus`, `micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp` to the four service poms (Boot-managed versions) (`micrometer-tracing-test` was added here and removed in group 4: tests use a real OTel SDK tracer instead); verify `./mvnw -q -DskipTests package` succeeds
- [x] 1.2 Add the shared `management.*` / `spring.kafka.*observation-enabled` block from design D2 (exposure `health,prometheus`, sampling 1.0, OTLP endpoint `localhost:4318`, `application` tag, HTTP histogram, `tasks.scheduled` observations off) to all four `application.yml`; verify each service's existing `ApplicationContextIT`/Kafka IT still passes
- [x] 1.3 Add a small `PrometheusEndpointIT` per service (`@AutoConfigureObservability`, OTLP export disabled) asserting `GET /actuator/prometheus` is `200`, contains `application="<service>"` and (after one request) `http_server_requests_seconds_bucket`; verify with `./mvnw verify -pl <service> -am -Dit.test=PrometheusEndpointIT` (added during implementation: `MetricsConfig` + `MetricsConfigTest` in bet/wallet/settlement dropping the wall-clock Kafka counter `kafka.consumer.coordinator.rebalance.latency.total`, which could go negative and fail the whole scrape)

## 2. bet-service: trace context through the outbox

- [x] 2.1 Flyway `V6__outbox_trace_context.sql` (`ALTER TABLE outbox ADD COLUMN trace_context varchar(512)`); `OutboxEntity` field + `traceContext()` accessor + extra `pending(...)` argument; verify `OutboxRecordsPersistenceIT` round-trips a value and `NULL`
- [x] 2.2 `adapters.outbound.outbox.OutboxTraceContext` (`capture()` → JSON of W3C headers or `null`; `restore(stored, name)` → child span or `null` for absent/malformed); verify unit test with `SimpleTracer`/OTel test tracer covers no span, valid, malformed, `tracestate` kept
- [x] 2.3 `JpaPlacedBets` and `OutboxAcceptedBets` store `capture()` in the record; verify existing unit/persistence tests pass with updated fixtures
- [x] 2.4 `OutboxRelay.send` publishes each record inside its restored span (design D3), unchanged ordering/stop-on-failure; verify `OutboxRelayTest` adds cases for restored context and malformed context (still marked sent)
- [x] 2.5 `OutboxTracingIT`: POST `/bets` with a known `traceparent` → outbox row stores that trace id and the `bet.placed` record header `traceparent` has the same trace id; funds-reserved message with header trace T → `bet.accepted` record header has trace T; verify the IT passes

## 3. wallet-service: trace context through the outbox

- [x] 3.1 Flyway `V4__outbox_trace_context.sql`; `OutboxEntity` field/accessor/`pending(...)` argument; verify persistence round-trip in an existing wallet IT or new persistence test
- [x] 3.2 Copy of `OutboxTraceContext` (+ its unit test) in `adapters.outbound.outbox`; `OutboxFundsOutcomes` stores `capture()`; verify unit tests pass
- [x] 3.3 `OutboxRelay.send` publishes inside the restored span; relay unit test for restored and malformed context; verify tests pass
- [x] 3.4 `OutboxTracingIT`: `bet.placed` with `traceparent` of trace T (funded wallet) → `wallet.funds-reserved` header has trace T; unfunded → `wallet.funds-rejected` header has trace T; malformed `bet.placed` → `bet.placed.DLT` record carries trace T; verify the IT passes

## 4. settlement-service: trace context through the outbox

- [x] 4.1 Flyway `V3__outbox_trace_context.sql`; `OutboxEntity` field/accessor/`pending(...)` argument; verify migration applies in the settlement ITs
- [x] 4.2 Copy of `OutboxTraceContext` (+ unit test); `OutboxSettlementAnnouncements` stores `capture()`; `OutboxRelay.send` inside restored span with relay unit tests; verify tests pass
- [x] 4.3 `OutboxTracingIT`: `match.events` FINISHED with trace T for a match with accepted bets → every `bet.settled` header has trace T; `bet.accepted` with trace T is processed in a span of trace T (assert via test span exporter/handler); verify the IT passes

## 5. bet-service: business metrics

- [x] 5.1 Port `application.port.out.BetMetrics` (`betPlaced`, `betAccepted(Duration)`, `betRejected(RejectionReason, Duration)`) + `InMemoryBetMetrics` test fake; verify ArchUnit `ArchitectureTest` still passes
- [x] 5.2 `PlaceBetService` calls `betPlaced()` only for a newly stored bet; verify `PlaceBetServiceTest` cases: new bet counts once, idempotent replay / `replayStored` / 409 / 429 / 503 do not count
- [x] 5.3 `RecordFundsOutcomeService` calls `betAccepted`/`betRejected` only when the transaction returned a changed bet, with duration from `createdAt` to the clock; verify `RecordFundsOutcomeServiceTest` cases: accept, reject per reason, duplicate event and already-decided bet do not count
- [x] 5.4 `adapters.outbound.metrics.MicrometerBetMetrics` with eagerly registered meters (`betstream.bets.placed`, `.accepted`, `.rejected{reason}` per enum value, timer `betstream.bets.decision{outcome}` with histogram) and wiring in `ApplicationConfig`; verify unit test with `SimpleMeterRegistry`
- [x] 5.5 `BetMetricsIT` (`@AutoConfigureObservability`): fresh scrape shows the counters at 0; place + replay → `betstream_bets_placed_total` +1; funds-reserved delivered twice → `betstream_bets_accepted_total` +1 and `betstream_bets_decision_seconds_count{outcome="accepted"}` +1; funds-rejected → `betstream_bets_rejected_total{reason="INSUFFICIENT_FUNDS"}` +1; verify the IT passes

## 6. Kafka and outbox metrics (bet, wallet, settlement)

- [x] 6.1 bet-service: `LoggingDeadLetterRecoverer` takes a `MeterRegistry`, increments `betstream.kafka.dlt.published{topic}` after a successful publish, counters pre-registered for its five consumed topics; `betstream.outbox.pending` gauge from `countByStatus(PENDING)`; verify `KafkaConsumerConfigTest` asserts the counter increments only on success
- [x] 6.2 wallet-service: same DLT counter (topics `bet.placed`, `bet.settled`) and outbox-pending gauge; verify unit test
- [x] 6.3 settlement-service: same DLT counter (topics `match.events`, `bet.accepted`) and outbox-pending gauge; verify unit test
- [x] 6.4 Extend each service's `PrometheusEndpointIT`: malformed message → `betstream_kafka_dlt_published_total{topic=...}` = 1; relay disabled (`betstream.outbox.enabled=false`) + 3 writes → `betstream_outbox_pending` ≥ 3; `kafka_consumer_fetch_manager_records_lag` present for a consumed topic; bet-service scrape with PostgreSQL stopped still returns `200` (in `KafkaOutageIT`-style isolated context); verify the ITs pass

## 7. Observability stack in Docker Compose

- [ ] 7.1 Pin current stable tags; add `infra/otel-collector/config.yaml` (OTLP grpc+http receivers → memory_limiter, batch → `otlp/tempo`) and `infra/tempo/tempo.yaml` (single binary, local storage, OTLP receiver); verify `docker run --rm ... otelcol-contrib validate --config` succeeds
- [ ] 7.2 Add `infra/prometheus/prometheus.yml` (10 s scrape of the four services' `/actuator/prometheus`, `metrics_path` set, job per service); verify `promtool check config` via the pinned image
- [ ] 7.3 Add `infra/grafana/provisioning/datasources/datasources.yaml` (Prometheus uid `prometheus`, Tempo uid `tempo`, default Prometheus) and `provisioning/dashboards/dashboards.yaml` (file provider → `/var/lib/grafana/dashboards`); verify YAML parses
- [ ] 7.4 Add `otel-collector`, `tempo`, `prometheus`, `grafana` to `docker-compose.yml` (ports 4317/4318/3200/9090/3030 via env vars, read-only config mounts, Grafana anonymous Admin, healthchecks for Prometheus/Grafana); set `MANAGEMENT_OTLP_TRACING_ENDPOINT=http://otel-collector:4318/v1/traces` on the four services (no `depends_on`); update the header comment and `.env.example`; verify `docker compose config --quiet` and `docker compose up -d --build --wait` exit 0
- [ ] 7.5 With the stack up: Prometheus `up` is 1 for all four targets, Grafana datasource health API passes for both datasources, and a `GET /matches` request shows up in Tempo search for `bet-service`; record the commands used in the task note

## 8. BetStream Grafana dashboard

- [ ] 8.1 `infra/grafana/dashboards/betstream.json` (title "BetStream", uid `betstream`, datasource uids from 7.3) with panels from design D8: bets/s, accepted vs rejected (by reason), consumer lag by service/topic, DLT per topic, outbox pending per service, HTTP p95 per service, decision-latency p95; verify `python3 -m json.tool` parses it
- [ ] 8.2 With the stack up and a few bets placed (frontend or curl), open the dashboard; verify bets/s, accepted and HTTP p95 panels show data and the others show 0 rather than "No data"; restart Grafana after editing a panel title in the JSON and verify the change appears

## 9. Verification tooling

- [ ] 9.1 `scripts/check-observability.sh` (parse every dashboard JSON with `python3 -m json.tool`, naming a broken file; `promtool check config` via the pinned `prom/prometheus` image with `--entrypoint promtool`) and call it from `scripts/verify.sh` after the Compose check; update the script header; verify it passes, and fails with the file name after temporarily breaking the dashboard JSON
- [ ] 9.2 `scripts/smoke-observability.sh` (manual, needs the running stack): generate a trace id, deposit, POST `/bets` with that `traceparent`, wait for `ACCEPTED`, poll Tempo `/api/traces/<id>` until spans of bet-service, wallet-service and settlement-service exist; check Prometheus `up` for four targets and presence of `betstream_bets_placed_total`; verify it exits 0 against `docker compose up -d --build --wait`
- [ ] 9.3 Short "Observability" note in `README.md` (URLs/ports of Grafana, Prometheus, Tempo; how to run the smoke script) — content only, no Stage 8 polish; verify links/ports match `docker-compose.yml`

## 10. Integration checks

- [ ] 10.1 Run `./scripts/verify.sh`; verify it exits 0
- [ ] 10.2 End-to-end on the full stack: run `scripts/smoke-observability.sh`; open the trace in Grafana Explore and verify one tree `POST /bets` → `bet.placed` (wallet) → `wallet.funds-reserved` (bet) → `bet.accepted` (settlement); stop `otel-collector`, place a bet and verify it is still `202` and becomes `ACCEPTED`

## Workflow follow-up

- Archive the change after review (`openspec archive 07-observability-otel-grafana`), which merges the new `distributed-tracing`, `service-metrics`, `observability-stack` specs and the `outbox-relay`, `local-environment`, `ci-pipeline` deltas.
