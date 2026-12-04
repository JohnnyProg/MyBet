# Design

## Context

See proposal.md (Why). Current state relevant to the approach:

- All four services are Spring Boot 3.5.16 with `spring-boot-starter-actuator`, exposing only `health`. No Micrometer registry or tracing bridge is on the classpath.
- Kafka is fully Boot-auto-configured: no service defines its own `KafkaTemplate`, producer/consumer factory or listener container factory; producer settings and error handling come from `DefaultKafkaProducerFactoryCustomizer` and a `CommonErrorHandler` bean. So `spring.kafka.template.observation-enabled` / `spring.kafka.listener.observation-enabled` reach every template and listener, and Boot's Kafka metrics auto-configuration attaches Micrometer listeners to the factories.
- bet-service, wallet-service and settlement-service each own an identical `outbox` table (no trace column) and an `OutboxRelay` (`@Scheduled`, one DB transaction per run, `FOR UPDATE SKIP LOCKED`, synchronous `send().get()` per record). Writers: `JpaPlacedBets`, `OutboxAcceptedBets` (bet), `OutboxFundsOutcomes` (wallet), `OutboxSettlementAnnouncements` (settlement).
- Dead-lettering is a `LoggingDeadLetterRecoverer` (subclass of `DeadLetterPublishingRecoverer`) in each consuming service's `KafkaConsumerConfig`.
- ArchUnit enforces: domain free of Spring/JPA/Kafka; application does not depend on adapters; event contracts only in adapters.
- `scripts/verify.sh` (= CI) runs `docker compose config --quiet` then `./mvnw verify`.

## Goals / Non-Goals

**Goals:**
- One connected trace per bet saga, including the hops through all three outboxes.
- Metrics that answer "how many bets per second, how many rejected and why, is anything lagging, stuck in an outbox or dead-lettered".
- Everything provisioned from files; `docker compose up` gives a working Grafana with no clicks.
- Automated proof (tests + verify.sh) that metrics exist and context crosses the outbox.

**Non-Goals:**
- Loki / log shipping (deferred; logs carry `traceId`/`spanId` for manual correlation).
- Linking the settlement trace (`match.events` FINISHED → `bet.settled` → wallet/bet) to each bet's placement trace (it is a separate trace started by odds-feed; span links are a possible later addition).
- JDBC-level spans, exemplars, Tempo metrics-generator / service graph, alerting rules.
- Production-grade retention, auth or HA of the observability stack.

## Decisions

### D1. No change to `common-events` contracts
Trace context travels only in Kafka **headers** (`traceparent`, `tracestate`), never in event payloads. `common-events` stays free of tracing dependencies; no event class, schema or serialization test changes. The outbox stores the context in a new column beside the payload, so the published payload remains byte-identical to the stored one (outbox-relay invariant).

### D2. Micrometer Tracing + OTel bridge, OTLP/HTTP, Boot-managed
Add to each service pom: `micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp`, `micrometer-registry-prometheus` (versions from the Boot BOM). Configuration (shared shape in every `application.yml`):

```yaml
management:
  endpoints.web.exposure.include: health,prometheus
  tracing.sampling.probability: 1.0
  otlp.tracing.endpoint: http://localhost:4318/v1/traces   # Compose overrides to otel-collector:4318
  metrics:
    tags.application: ${spring.application.name}
    distribution.percentiles-histogram.http.server.requests: true
  observations.enable.tasks.scheduled: false               # see D4
spring.kafka:
  template.observation-enabled: true
  listener.observation-enabled: true
```

*Alternative*: OpenTelemetry Java agent. Rejected: a second instrumentation model next to Micrometer, a JVM agent in the Dockerfile and host runs, and it would not know about our outbox anyway. *Alternative*: push metrics via OTLP to the collector. Rejected: the requirement is an `/actuator/prometheus` endpoint, and pull scraping keeps metrics working with the collector down.

Log correlation needs no code: with a tracer present Boot's default `logging.pattern.correlation` prints `[app,traceId,spanId]`.

### D3. Trace context through the outbox
**Schema** — additive migration per service: `ALTER TABLE outbox ADD COLUMN trace_context varchar(512)` (bet_db `V6__outbox_trace_context.sql`, wallet_db `V4__…`, settlement_db `V3__…`). Nullable: old rows and rows written without a trace keep `NULL`.

**Format** — the W3C propagation headers as a small JSON object, e.g. `{"traceparent":"00-<trace>-<span>-01"}` (plus `tracestate` when present). JSON of a header map rather than a bare `traceparent` string so `tracestate`/baggage can be added without another migration; 512 chars bounds it.

**Capture (write side)** — a per-service adapter component `OutboxTraceContext` in `adapters.outbound.outbox` with two operations: `String capture()` (inject the current span's context via Micrometer `Propagator` into a map → JSON, or `null` if there is no current span) and `Span restore(String stored, String name)`. `OutboxEntity.pending(...)` gains a `traceContext` argument; each writer calls `capture()` while still inside the business transaction and thread, where the HTTP server span (bet placement) or listener span (wallet, bet decisions, settlement) is current. The application layer and domain are untouched: capture is an outbound-adapter concern, exactly like serializing the payload. Each service gets its own copy (as with the existing relays) — no shared module, keeping services independently deployable.

**Restore (relay side)** — for each record, in `OutboxRelay.send(record)`:

```
Span span = traceContext.restore(record.traceContext(), "outbox publish " + topic)   // child of stored context, or null
try (Tracer.SpanInScope ws = span == null ? null : tracer.withSpan(span.start())) {
    kafka.send(topic, key, payload).get(timeout)      // template observation injects traceparent from current span
} finally { span.end() }
```

The Kafka template's observation creates the producer span as a child of the current span and injects `traceparent` into the record headers, so the consumer continues the original trace. Malformed or absent context → `restore` returns `null`, the record is published in a fresh trace (spec: "Unreadable stored context"); a parse failure is logged at debug and never fails the run. Order, locking, ack handling and the stop-at-first-failure rule are unchanged.

*Alternative*: write the `traceparent` header manually into a `ProducerRecord` and skip the restored span. Kept as the fallback if D4's assumption does not hold (see Risks), but the span-based version also shows the outbox dwell time as a visible gap/span in Tempo, which is the interesting part for a demo of a Kafka outage.

*Alternative*: Debezium/CDC-style header columns or storing a full span. Rejected as heavier than needed.

### D4. No observation for `@Scheduled` runs
Boot observes `@Scheduled` executions when an `ObservationRegistry` exists. The relays run every 500 ms in three services and the odds simulator on its own schedule: each run would be a root trace, flooding Tempo, and — worse — the relay run's observation would become the *parent* of the template's producer observation instead of the restored span. Disabling the `tasks.scheduled` observations makes the restored span the only current context during `send`, and removes the noise. odds-feed's sends still produce traces (one per published event, rooted at the producer span), which is what we want for `odds.updated` processing in bet-service.

### D5. Business metrics through an application out-port (bet-service)
`application.port.out.BetMetrics` with `betPlaced()`, `betAccepted(Duration sincePlacement)`, `betRejected(RejectionReason, Duration sincePlacement)`; adapter `adapters.outbound.metrics.MicrometerBetMetrics`. Called by:
- `PlaceBetService` only on the path that actually stored a new bet (not idempotent replays, not `replayStored`, not exceptions);
- `RecordFundsOutcomeService` only after the transaction returned a changed bet (the existing `Optional<Bet> next` branch) — so duplicates and already-decided bets are not counted.

Meters (Prometheus names): `betstream_bets_placed_total`, `betstream_bets_accepted_total`, `betstream_bets_rejected_total{reason}`, `betstream_bets_decision_seconds{outcome}` (Timer; duration = decision clock instant − `bet.createdAt()`). All counters are registered eagerly in the adapter's constructor (one per `RejectionReason`), so they exist at 0 from startup.

*Alternative*: count in the web/Kafka adapters or with `@Counted`. Rejected: adapters cannot tell a new bet from a replay or a duplicate event; only the application service knows. A port keeps Micrometer out of `application` (ArchUnit-clean; unit tests get an in-memory `BetMetrics` like the other in-memory fakes).

### D6. Infrastructure metrics registered in adapters/config
- **DLT**: `LoggingDeadLetterRecoverer` takes a `MeterRegistry`; after `super.accept(...)` returns (publication succeeded; it throws otherwise) it increments `betstream.kafka.dlt.published{topic=<original topic>}`. Counters are pre-registered for the topics each service consumes, so DLT panels show 0 rather than "no data".
- **Outbox pending**: a `Gauge` `betstream.outbox.pending` per service (`adapters.outbound.metrics.OutboxPendingGauge`), whose value `SpringDataOutboxRepository.countByStatus(PENDING)` (served by the partial index `outbox_pending_idx`) refreshes in the background every 5 s, so a scrape never touches the database. A failing count (DB down) makes it `NaN`; scrape stays `200`.
- **Consumer lag**: no custom code — Boot's `MicrometerConsumerListener` exposes `kafka_consumer_fetch_manager_records_lag{topic,partition,client_id}` and `..._records_lag_max`. *Alternative*: a `kafka-exporter` container for broker-side group lag (visible even when a consumer is dead). Rejected for now to keep the stack lean; noted in Risks.

### D7. Observability stack in Compose
| Service | Image (pin exact tag at implementation) | Host port (env var) | Config |
|---|---|---|---|
| `otel-collector` | `otel/opentelemetry-collector-contrib` | 4317, 4318 (`OTEL_GRPC_PORT`, `OTEL_HTTP_PORT`) | `infra/otel-collector/config.yaml`: `otlp` receiver (grpc+http) → `memory_limiter`, `batch` → `otlp/tempo` exporter (insecure) |
| `tempo` | `grafana/tempo` | 3200 (`TEMPO_PORT`) | `infra/tempo/tempo.yaml`: single binary, local storage, OTLP grpc receiver (internal only) |
| `prometheus` | `prom/prometheus` | 9090 (`PROMETHEUS_PORT`) | `infra/prometheus/prometheus.yml`: 10 s scrape of `odds-feed:8081`, `bet-service:8082`, `wallet-service:8083`, `settlement-service:8084` at `/actuator/prometheus` |
| `grafana` | `grafana/grafana` | 3030 (`GRAFANA_PORT`) | `infra/grafana/provisioning/{datasources,dashboards}/`, `infra/grafana/dashboards/betstream.json`; anonymous Admin, login form disabled |

- Grafana on **3030**, not 3001: the frontend uses 3000 and the existing spec's override example is 3001.
- Datasources have fixed `uid`s (`prometheus`, `tempo`) referenced by the dashboard JSON, so provisioning is deterministic.
- Application services get `MANAGEMENT_OTLP_TRACING_ENDPOINT: http://otel-collector:4318/v1/traces`. They do **not** `depends_on` the collector: tracing must never gate startup (spec "Tracing never affects business behavior").
- Healthchecks: Prometheus and Grafana have `wget` → HTTP healthchecks; collector and Tempo images are distroless → no healthcheck ("running" for `--wait`).
- Prometheus keeps no volume (2 days of in-container data, local and disposable). Tempo uses a named volume `tempo-data` for `/var/tempo`: its distroless, non-root image needs a writable directory there (`docker compose down -v` clears it).
- Pinned tags: collector `0.166.0`, Tempo `2.10.10`, Prometheus `v3.16.0`, Grafana `13.3.2`. Tempo stays on 2.x: 3.x replaced the single-binary configuration (e.g. no `compactor` block) with a Kafka-based ingest architecture.
- The added containers take ~0.9 GB; with them, a cold `up --build` on a 4-CPU/8 GB machine started bet/wallet-service in ~190 s, so the Java services' healthcheck `start_period` is 120 s (was 60 s).

### D8. Dashboard queries (BetStream)
- Bets/s: `sum(rate(betstream_bets_placed_total[1m]))`
- Accepted vs rejected: `sum(rate(betstream_bets_accepted_total[1m]))`, `sum by (reason)(rate(betstream_bets_rejected_total[1m]))`
- Consumer lag: `max by (application, topic)(label_replace(kafka_consumer_fetch_manager_records_lag, "topic", "$1.$2", "topic", "([a-z]+)_(.+)"))` — Kafka's client metrics sometimes label the topic with `_` for `.`; the replace maps `match_events` back to `match.events` so both spellings merge
- DLT: `sum by (application, topic)(increase(betstream_kafka_dlt_published_total[5m]))` + stat of totals
- Outbox pending: `betstream_outbox_pending` by application
- HTTP p95: `histogram_quantile(0.95, sum by (le, application)(rate(http_server_requests_seconds_bucket{uri!~"/actuator.*|/bets/stream"}[1m])))` (SSE stream excluded: its requests last minutes)
- Plus a decision-latency p95 panel from `betstream_bets_decision_seconds_bucket` (histogram enabled for that timer).

### D9. Verification
- **Metrics ITs** (`ObservabilityIT` in bet, wallet, settlement; a lighter one in odds-feed) with `@AutoConfigureObservability` (Boot disables metrics export and tracing in tests otherwise) and `management.otlp.tracing.export.enabled=false`. Drive a real flow with Testcontainers, scrape `/actuator/prometheus` over HTTP, assert names/tags/values from the service-metrics spec.
- **Trace propagation ITs**: post a bet with a known `traceparent` → assert outbox row `trace_context` holds that trace id and the `bet.placed` record header carries it; wallet: publish `bet.placed` with a header → funds outcome record header carries the same trace id; settlement: `match.events` FINISHED with a header → `bet.settled` header. Plus a unit test of `OutboxTraceContext` (null/malformed/valid) using `micrometer-tracing-test`'s `SimpleTracer`, and relay unit tests for the restored-parent path.
- **verify.sh**: after `docker compose config --quiet`, run `scripts/check-observability.sh`: parse every `infra/grafana/dashboards/*.json` (`python3 -m json.tool`, available on CI runners), and `promtool check config` via the pinned `prom/prometheus` image (`--entrypoint promtool`).
- **Manual end-to-end** `scripts/smoke-observability.sh` (needs the running stack, not in CI): generate a trace id, deposit, post a bet with that `traceparent`, wait for `ACCEPTED`, then poll Tempo `GET /api/traces/<id>` until spans of bet-service, wallet-service and settlement-service are present; also check Prometheus `up` for the four targets and that `betstream_bets_placed_total` exists.

## Risks / Trade-offs

- [Template observation might not take the restored span as parent (e.g. a current observation still present)] → D4 removes the scheduled observation; the relay IT asserts the header's trace id. Fallback: inject headers manually via `Propagator` into a `ProducerRecord` for relay sends.
- [Client-side lag metric disappears when a consumer is down or unassigned — exactly when lag matters] → Acceptable locally; outbox-pending and DLT panels cover other stuck states. A `kafka-exporter` container can be added later without spec changes to the dashboard intent.
- [100 % sampling + odds simulator = many traces] → Local only, Tempo local storage with short retention; sampling probability is a property (`MANAGEMENT_TRACING_SAMPLING_PROBABILITY`).
- [Outbox pending gauge runs a `count(*)` per scrape] → Partial index on pending rows, 10 s scrape, three services: negligible.
- [Long-lived SSE requests skew HTTP metrics/traces] → Excluded from the p95 query; spans for streams are long but harmless.
- [Metric names are now a contract for the dashboard] → Fixed in the service-metrics spec; dashboard JSON is validated in verify.sh and covered by ITs on names.
- [A Kafka client counter measured with the wall clock (`kafka.consumer.coordinator.rebalance.latency.total`) goes negative after a clock step (seen on WSL2: −291 ms); Prometheus rejects negative counters and the *whole* scrape returns 500] → `MetricsConfig` in bet/wallet/settlement denies that one meter with a `MeterFilter` (its `avg`/`max` gauges remain); unit-tested in `MetricsConfigTest`. Found while implementing task 1.3.
- [Per-topic/partition lag series (`kafka_consumer_fetch_manager_records_lag{topic,partition}`) appear only after Micrometer's `KafkaClientMetrics` refresh, which runs every 60 s (a private constant) — so up to a minute after partitions are assigned] → Acceptable for a dashboard; the IT waits up to 90 s for it. `records_lag_max` (per client, no topic) is available at once.
- [Counting pending outbox rows on every scrape would block a scrape for Hikari's 30 s connection timeout when PostgreSQL is unreachable — longer than Prometheus' scrape timeout] → `OutboxPendingGauge` reads a value refreshed in the background every 5 s (`betstream.metrics.outbox-pending-refresh`), `NaN` while the count fails (refines D6; found in task 6.1).
- [Collector or Tempo down] → OTLP exporter batches asynchronously and drops on failure; no `depends_on`; tests run with export disabled.

## Migration Plan

1. Migrations are additive and nullable; rolling back the code leaves an unused column (harmless). Existing pending rows publish without context.
2. `docker compose up -d --build --wait` picks up new services; `docker compose down -v` is not required.
3. Rollback: revert the commit; the extra column can stay or be dropped in a later migration.

