# Spec Delta

## MODIFIED Requirements

### Requirement: One-command local stack
The repository SHALL provide a Docker Compose definition at its root. It SHALL start with one command Kafka, PostgreSQL, Redis and Kafka UI, together with the four application services (odds-feed, bet-service, wallet-service, settlement-service) and the frontend, built from the repository source. Every infrastructure and application service SHALL report healthy once ready.

#### Scenario: Stack comes up healthy
- **WHEN** a developer runs `docker compose up -d --wait` at the repository root
- **THEN** the command exits with status 0 and `docker compose ps` shows kafka, postgres, redis, odds-feed, bet-service, wallet-service, settlement-service and frontend as healthy, and kafka-ui as running

#### Scenario: Configuration is valid
- **WHEN** a developer runs `docker compose config --quiet`
- **THEN** the command exits with status 0

#### Scenario: System playable after start
- **GIVEN** the stack was started with `docker compose up -d --wait`
- **WHEN** a developer opens the frontend URL in a browser
- **THEN** the Client view lists the simulated matches from odds-feed with live odds

### Requirement: Automated local smoke check
The repository SHALL provide one script that, on a developer machine, starts the infrastructure services and checks every guarantee of this capability that can be tested from outside the containers: Kafka round-trip on both listeners, database ownership and cross-database denial, Redis `PING`, and Kafka UI reachability. The script SHALL exit 0 only if all checks pass. It SHALL NOT need to build or start the application services.

#### Scenario: Healthy stack
- **WHEN** a developer runs `./scripts/smoke-infra.sh` with Docker running
- **THEN** each check is reported as passed and the script exits with status 0

#### Scenario: Broken guarantee
- **GIVEN** the `bet_db` database grants `CONNECT` to `PUBLIC`
- **WHEN** a developer runs `./scripts/smoke-infra.sh`
- **THEN** the script reports the cross-database check as failed and exits with a non-zero status

## ADDED Requirements

### Requirement: Infrastructure-only start
A developer SHALL be able to start only the infrastructure, without building or running any application container, by naming the infrastructure services in `docker compose up`. A service started on the host with its default settings SHALL then connect to that infrastructure.

#### Scenario: Run a service from the IDE
- **WHEN** a developer runs `docker compose up -d --wait kafka postgres redis kafka-ui` and then `./mvnw -pl bet-service -am spring-boot:run`
- **THEN** no application container is running and bet-service reports `UP` on `localhost:8082/actuator/health`

### Requirement: Containerized services use container networking
In Compose, the application services SHALL connect to Kafka through the internal listener (`kafka:29092`), and to PostgreSQL and Redis by their service names. Each service SHALL use its own database role and database. Each service SHALL start only after the infrastructure it uses is healthy.

#### Scenario: Saga across containers
- **GIVEN** the full stack is running
- **WHEN** a user deposits 100 and places a bet of 10 through the frontend
- **THEN** the bet becomes ACCEPTED and the wallet shows reserved 10.00

### Requirement: Application ports exposed on the host
Each application service SHALL be reachable from the host on its fixed port (odds-feed 8081, bet-service 8082, wallet-service 8083, settlement-service 8084), so that Swagger UI and actuator stay usable. The frontend SHALL be reachable on port 3000. Every one of these host ports SHALL be overridable through `.env`, and `.env.example` SHALL document them.

#### Scenario: Frontend port override
- **GIVEN** `.env` sets the frontend port to 3001
- **WHEN** the stack is started
- **THEN** the UI is reachable at `localhost:3001`
