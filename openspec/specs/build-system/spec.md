# build-system Specification

## Purpose

Defines the BetStream multi-module Maven build: which modules exist, how the whole project is built, tested and run locally with one wrapper command, and the structural rules every module must satisfy.

## Requirements

### Requirement: Single-command build of all modules
The project SHALL be built and tested from the repository root with one Maven Wrapper command, without a locally installed Maven. The build SHALL include exactly the modules `common-events`, `odds-feed`, `bet-service`, `wallet-service` and `settlement-service`.

#### Scenario: Clean build succeeds
- **GIVEN** a fresh clone and JDK 21 available
- **WHEN** a developer runs `./mvnw verify` at the repository root
- **THEN** the command exits with status 0 and every one of the five modules is compiled and tested

#### Scenario: Module inventory
- **WHEN** a developer runs `./mvnw validate`
- **THEN** the reactor summary lists exactly the root project and the five modules `common-events`, `odds-feed`, `bet-service`, `wallet-service` and `settlement-service`

### Requirement: Pinned Maven version
The Maven Wrapper SHALL download exactly one pinned Maven version and SHALL verify the downloaded distribution against a recorded SHA-256 checksum before using it.

#### Scenario: Same Maven everywhere
- **WHEN** `./mvnw --version` is run on two different machines
- **THEN** both report the same Maven version

#### Scenario: Checksum mismatch
- **GIVEN** the recorded checksum does not match the downloaded distribution
- **WHEN** a developer runs `./mvnw` with an empty wrapper cache
- **THEN** the wrapper aborts before running any build

### Requirement: Java 21 target
All modules SHALL compile to Java 21 bytecode, and the build SHALL fail immediately with a clear message when run on a JDK older than 21.

#### Scenario: Bytecode level
- **WHEN** any module's compiled classes are inspected
- **THEN** their class file major version is 65 (Java 21)

#### Scenario: Old JDK rejected
- **GIVEN** `JAVA_HOME` points to JDK 17
- **WHEN** a developer runs `./mvnw verify`
- **THEN** the build fails before compilation with a message stating that Java 21 or newer is required

### Requirement: Centralised dependency versions
Third-party library and plugin versions SHALL be declared once in the root build, and module build files SHALL reference them without repeating version numbers.

#### Scenario: Version bump in one place
- **WHEN** a developer changes the Spring Boot version in the root build file
- **THEN** every Spring Boot module builds against the new version with no edits to module build files

### Requirement: Event contract module is framework-free
The `common-events` module SHALL be a plain Java library that does not depend on Spring, JPA or Kafka client libraries, so that any service and its domain layer can use it.

#### Scenario: No framework on the classpath
- **WHEN** a developer runs `./mvnw -pl common-events dependency:tree -Dscope=runtime`
- **THEN** no `org.springframework`, `jakarta.persistence` or `org.apache.kafka` artifact appears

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

### Requirement: Hexagonal package layout per service
Each service module SHALL contain the packages `domain`, `application`, `adapters.inbound` (the rules' `adapters/in`; `in` is a Java keyword) and `adapters.outbound` (`adapters/out`) under its base package.

#### Scenario: Packages present
- **WHEN** a service module's main source tree is listed
- **THEN** the four packages `domain`, `application`, `adapters/inbound` and `adapters/outbound` exist under the module's base package

### Requirement: Domain layer independence is enforced
Each service module's build SHALL fail if any class in its `domain` package depends on Spring, JPA (`jakarta.persistence`) or Kafka types.

#### Scenario: Violation breaks the build
- **GIVEN** a class in `bet-service`'s `domain` package that imports an `org.springframework` type
- **WHEN** a developer runs `./mvnw -pl bet-service test`
- **THEN** the build fails with a message naming the offending class and dependency

#### Scenario: Clean domain passes
- **WHEN** the `domain` package contains no such dependencies
- **THEN** the architecture check passes
