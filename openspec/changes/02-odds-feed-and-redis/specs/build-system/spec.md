# Spec Delta

## MODIFIED Requirements

### Requirement: Service modules are bootable applications
Each of `odds-feed`, `bet-service`, `wallet-service` and `settlement-service` SHALL be a Spring Boot 3.x application packaged as an executable JAR. A service that uses no external infrastructure SHALL have its context start without any running. A service that does (currently `odds-feed` and `bet-service`) SHALL test its context against containers the test starts itself: the build needs Docker, never the local stack.

#### Scenario: Context starts in tests
- **WHEN** the test suite of `wallet-service` or `settlement-service` runs with Kafka, PostgreSQL and Redis stopped
- **THEN** a test that starts the full application context passes

#### Scenario: Infrastructure-backed context test
- **GIVEN** Docker is available and the local Compose stack is stopped
- **WHEN** the test suite of `odds-feed` or `bet-service` runs
- **THEN** a test that starts the full application context against containers started by the test passes

#### Scenario: Executable artifact
- **WHEN** a developer runs `./mvnw -pl bet-service -am package`
- **THEN** an executable JAR is produced under `bet-service/target/`

### Requirement: Services run locally on fixed ports
Each service SHALL be startable on a developer machine from the wrapper or from its JAR, listening on its own default port — `odds-feed` 8081, `bet-service` 8082, `wallet-service` 8083, `settlement-service` 8084 — and SHALL report `UP` on `/actuator/health`. Services that use infrastructure SHALL connect to the local stack (`docker compose up -d --wait`) with its default settings and need no further configuration.

#### Scenario: Run with the wrapper
- **WHEN** a developer runs `./mvnw -pl wallet-service spring-boot:run`
- **THEN** `GET http://localhost:8083/actuator/health` returns HTTP 200 with status `UP`

#### Scenario: Run from the JAR
- **GIVEN** the project was packaged and the local stack is running
- **WHEN** a developer runs `java -jar` on the `odds-feed` JAR
- **THEN** `GET http://localhost:8081/actuator/health` returns HTTP 200 with status `UP`

#### Scenario: Infrastructure-backed service against the local stack
- **GIVEN** the local stack is running
- **WHEN** a developer runs `./mvnw -pl bet-service -am spring-boot:run`
- **THEN** `GET http://localhost:8082/actuator/health` returns HTTP 200 with status `UP`

#### Scenario: All services side by side
- **WHEN** all four services are started at the same time on one machine
- **THEN** none fails because of a port conflict
