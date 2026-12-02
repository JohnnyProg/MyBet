# BetStream - Project Rules

## Tech Stack
- Java 21, Spring Boot 3.x, Maven
- Kafka (KRaft), PostgreSQL (separate schema/DB per service), Redis
- JUnit 5, Mockito, Testcontainers (Kafka, Postgres, Redis)
- OpenTelemetry + Prometheus + Grafana + Tempo

## Architecture Invariants (STRICT)
1. **Hexagonal Architecture** inside every service: `domain`, `application`, `adapters/in`, `adapters/out`.
   - `domain` must NOT depend on Spring, JPA, or Kafka annotations.
   - `adapters/in` / `adapters/out` map to Java packages `adapters.inbound` / `adapters.outbound` (`in` is a Java keyword and cannot be a package name).
2. **Database Isolation**: Services never share tables or databases.
3. **Contract-First for Events**: Any change to Kafka payloads must be defined in `common-events` module first, with serialization tests, before implementing producers/consumers.
4. **Reliability Patterns**:
   - All business writes that emit Kafka events MUST use a `Transactional Outbox` table in the same DB transaction.
   - All Kafka consumers MUST use idempotent processing via `processed_events(event_id)` in the same DB transaction.
   - Wallet mutations MUST use optimistic locking (`@Version`) + DB constraint `CHECK (available >= 0)`.

## Workflow & Code Review Rules
- Implement tasks from `tasks.md` in order, one at a time; run the task's verification/relevant tests and tick it off before starting the next.
- Continue through small tasks (housekeeping, config, docs, single-file additions) without stopping.
- STOP for my review of the diff only at checkpoints:
  - after finishing a whole task group (a `## N.` section in `tasks.md`) that changed code, build, infrastructure or CI;
  - after any single task that adds or changes a module, the build (`pom.xml`), `docker-compose.yml`, the CI workflow, or a Kafka event contract;
  - immediately when blocked, when a test fails and the fix isn't obvious, or when the work needs to deviate from the spec/design.
- Never silently skip failing tests or weaken assertions.
