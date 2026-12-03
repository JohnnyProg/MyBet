# Spec Delta

## MODIFIED Requirements

### Requirement: One-command local stack
The repository SHALL provide a Docker Compose definition at its root. It SHALL start with one command Kafka, PostgreSQL, Redis and Kafka UI, together with the four application services (odds-feed, bet-service, wallet-service, settlement-service) and the frontend, built from the repository source, and the observability services (OpenTelemetry collector, Tempo, Prometheus, Grafana). Every infrastructure and application service SHALL report healthy once ready.

#### Scenario: Stack comes up healthy
- **WHEN** a developer runs `docker compose up -d --wait` at the repository root
- **THEN** the command exits with status 0 and `docker compose ps` shows kafka, postgres, redis, odds-feed, bet-service, wallet-service, settlement-service and frontend as healthy, and kafka-ui, otel-collector, tempo, prometheus and grafana as running

#### Scenario: Configuration is valid
- **WHEN** a developer runs `docker compose config --quiet`
- **THEN** the command exits with status 0

#### Scenario: System playable after start
- **GIVEN** the stack was started with `docker compose up -d --wait`
- **WHEN** a developer opens the frontend URL in a browser
- **THEN** the Client view lists the simulated matches from odds-feed with live odds

## ADDED Requirements

### Requirement: Services export telemetry inside the stack
In Compose, the application services SHALL send their spans to the collector by its service name, and Prometheus SHALL scrape them by their service names. A service started on the host with its default settings SHALL send its spans to the collector's host port.

#### Scenario: Containerized service traced
- **GIVEN** the full stack is running
- **WHEN** a user places a bet through the frontend
- **THEN** the bet's trace is found in Tempo
