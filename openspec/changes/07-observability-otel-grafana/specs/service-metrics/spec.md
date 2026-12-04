# Spec Delta

## Purpose

Defines the metrics every BetStream service exposes for scraping — their endpoint, names, tags and meaning — so that dashboards and alerts can rely on them as a stable contract.

## ADDED Requirements

### Requirement: Prometheus endpoint on every service
odds-feed, bet-service, wallet-service and settlement-service SHALL each expose their metrics in Prometheus text format at `GET /actuator/prometheus`, without authentication, on their application port. Every metric SHALL carry an `application` tag with the service's name.

#### Scenario: Scrape a service
- **WHEN** a client requests `GET /actuator/prometheus` from wallet-service
- **THEN** the response is `200` in Prometheus text format and its metrics carry `application="wallet-service"`

### Requirement: HTTP latency percentiles computable
Each service's HTTP server request timings SHALL be exposed as histograms per endpoint (URI template, method, status), so that the 95th percentile latency can be computed from scraped data.

#### Scenario: Histogram buckets present
- **GIVEN** bet-service has served `GET /matches`
- **WHEN** its metrics are scraped
- **THEN** `http_server_requests_seconds_bucket` series exist for `uri="/matches"`

### Requirement: Bets placed counted
bet-service SHALL expose a counter `betstream_bets_placed_total` incremented once per newly placed bet (a `POST /bets` answered `202` that created a bet). Replays of an idempotent request and refused requests (`409`, `429`, `4xx` validation, `503`) SHALL NOT increment it.

#### Scenario: Placement and replay
- **GIVEN** the counter is at N
- **WHEN** a bet is posted and the same request is replayed with the same `Idempotency-Key`
- **THEN** the counter is N + 1

### Requirement: Bet decisions counted
bet-service SHALL expose a counter `betstream_bets_accepted_total` and a counter `betstream_bets_rejected_total` tagged with `reason` (`INSUFFICIENT_FUNDS`, `WALLET_NOT_FOUND`). Each SHALL be incremented once per bet that actually changes to that status; redelivered outcome events SHALL NOT increment them. Both SHALL be present with value 0 from startup.

#### Scenario: Accepted bet
- **WHEN** a bet changes from `PENDING` to `ACCEPTED`, and the funds-reserved event is then delivered again
- **THEN** `betstream_bets_accepted_total` has increased by exactly 1

#### Scenario: Rejected bet
- **WHEN** a bet is rejected for insufficient funds
- **THEN** `betstream_bets_rejected_total{reason="INSUFFICIENT_FUNDS"}` increases by 1

#### Scenario: Fresh service
- **WHEN** bet-service has just started
- **THEN** its scrape contains `betstream_bets_accepted_total` and `betstream_bets_rejected_total` for each reason, all 0

### Requirement: Bet decision latency measured
bet-service SHALL expose a timer `betstream_bets_decision_seconds`, tagged with `outcome` (`accepted`, `rejected`), recording for each decided bet the time from its placement to its decision.

#### Scenario: Decided bet timed
- **WHEN** a bet placed at t0 is accepted at t1
- **THEN** `betstream_bets_decision_seconds_count{outcome="accepted"}` increases by 1 and its sum by about t1 − t0

### Requirement: Dead-lettered messages counted
bet-service, wallet-service and settlement-service SHALL each expose a counter `betstream_kafka_dlt_published_total` tagged with the original `topic`, incremented once per message successfully published to that topic's dead-letter topic.

#### Scenario: Unreadable bet.placed
- **WHEN** wallet-service dead-letters an unreadable `bet.placed` message
- **THEN** wallet-service's `betstream_kafka_dlt_published_total{topic="bet.placed"}` increases by 1

### Requirement: Pending outbox records measured
bet-service, wallet-service and settlement-service SHALL each expose a gauge `betstream_outbox_pending` equal to the number of records in their outbox that are not yet sent, at the time of the scrape.

#### Scenario: Relay disabled
- **GIVEN** bet-service's relay is disabled
- **WHEN** three bets are placed and the metrics are scraped
- **THEN** `betstream_outbox_pending` is at least 3

#### Scenario: Records published
- **GIVEN** the relay is enabled and Kafka is reachable
- **WHEN** all pending records have been published
- **THEN** `betstream_outbox_pending` is 0

### Requirement: Kafka consumer lag exposed
Every service with Kafka listeners SHALL expose the consumer lag reported by its Kafka consumers, per topic and partition, and the Kafka producer and consumer client metrics, under the `kafka_consumer_*` and `kafka_producer_*` names.

#### Scenario: Lag metric present
- **GIVEN** bet-service's listeners have been assigned partitions for at least a minute
- **WHEN** its metrics are scraped
- **THEN** `kafka_consumer_fetch_manager_records_lag` series exist with `topic` and `partition` labels (Kafka may write the topic with `_` instead of `.`, e.g. `odds_updated`)

### Requirement: Scraping is cheap and safe
Scraping the metrics endpoint SHALL NOT change application state and SHALL NOT fail when PostgreSQL, Redis or Kafka is unavailable; metrics that cannot be read at that moment MAY be omitted or reported as not-a-number.

#### Scenario: Database down
- **GIVEN** PostgreSQL is stopped
- **WHEN** bet-service's metrics are scraped
- **THEN** the response is `200`
