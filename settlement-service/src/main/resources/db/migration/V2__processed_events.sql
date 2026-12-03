-- Stage 6: idempotent consumers. Every consumed event settlement-service applies is recorded here by its eventId,
-- in the same transaction as the changes it causes; a second delivery of the same eventId changes nothing.
CREATE TABLE processed_events (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL
);
