-- Stage 7: the W3C trace context (JSON of propagation headers, e.g. {"traceparent":"00-..."}) of the
-- transaction that wrote the record. The relay publishes the record as a continuation of that trace.
-- NULL for records written without an active trace, and for records written before this migration.
ALTER TABLE outbox ADD COLUMN trace_context varchar(512);
