# Spec Delta

## Purpose

Defines the observability services of the local stack — trace collector, trace store, metrics store and Grafana — and the datasources and BetStream dashboard they come provisioned with, so that traces and metrics of a running system are inspectable without manual setup.

## ADDED Requirements

### Requirement: Trace pipeline in the local stack
The local stack SHALL run an OpenTelemetry collector that accepts OTLP over gRPC and HTTP from the application containers and from services run on the host, and forwards traces to Tempo. Tempo's query API SHALL be reachable from the host.

#### Scenario: Host-run service exports traces
- **GIVEN** the infrastructure and observability services are running and bet-service runs on the host with default settings
- **WHEN** a request is made to bet-service
- **THEN** its trace can be fetched from Tempo's API on the host

### Requirement: Metrics scraped from every service
The local stack SHALL run Prometheus scraping `/actuator/prometheus` of odds-feed, bet-service, wallet-service and settlement-service at an interval of at most 15 seconds. Prometheus's UI and API SHALL be reachable from the host.

#### Scenario: All targets up
- **GIVEN** the full stack has been running for 30 seconds
- **WHEN** a developer queries Prometheus for `up`
- **THEN** each of the four services has a target with value 1

### Requirement: Grafana provisioned from the repository
The local stack SHALL run Grafana with a Prometheus datasource and a Tempo datasource provisioned from files in the repository, without login for local viewing. Traces and metrics SHALL be explorable without any manual configuration.

#### Scenario: Datasources ready
- **WHEN** a developer opens Grafana on a freshly started stack
- **THEN** the Prometheus and Tempo datasources exist and both pass Grafana's connection test

#### Scenario: Trace search
- **GIVEN** a bet was placed
- **WHEN** a developer searches Tempo in Grafana's Explore view for service `bet-service`
- **THEN** the trace of that bet is listed and opens as a span tree across services

### Requirement: BetStream dashboard
Grafana SHALL come with a provisioned dashboard titled "BetStream", stored as JSON in the repository, with at least these panels:
- bets placed per second;
- accepted vs rejected bets per second (rejected by reason);
- Kafka consumer lag per service and topic;
- dead-lettered messages per topic;
- pending outbox records per service;
- HTTP p95 latency per service.

#### Scenario: Dashboard shows activity
- **GIVEN** the full stack is running and bets are being placed
- **WHEN** a developer opens the BetStream dashboard
- **THEN** the bets-placed and accepted panels show non-zero rates and the HTTP p95 panel shows bet-service's latency

#### Scenario: Dashboard is code
- **WHEN** the dashboard JSON in the repository changes and Grafana is restarted
- **THEN** the dashboard shown reflects the change without manual import

### Requirement: Observability services reachable on overridable ports
Grafana SHALL be reachable from the host on port 3030, Prometheus on 9090, Tempo's API on 3200, and the collector's OTLP receivers on 4317 (gRPC) and 4318 (HTTP). Each port SHALL be overridable through `.env`, and `.env.example` SHALL document them.

#### Scenario: Default Grafana port
- **GIVEN** no `.env` overrides
- **WHEN** the stack is started
- **THEN** Grafana is reachable at `localhost:3030`
