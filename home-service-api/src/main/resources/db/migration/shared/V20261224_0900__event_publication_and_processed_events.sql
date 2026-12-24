-- Transactional outbox and idempotent consumers (P0.10, Design §15.8).

-- Spring Modulith's event publication registry (JDBC store, schema v2 of Spring Modulith 2.2,
-- copied from spring-modulith-events-jdbc's schemas/v2/schema-postgresql.sql). One row is written
-- per event and transactional listener, in the same transaction as the state change that
-- published the event, so a rolled-back change leaves no row and a committed one survives a crash.
-- Flyway owns this table; Spring Modulith's own schema initialisation stays disabled.
CREATE TABLE event_publication
(
    id                     UUID NOT NULL,
    listener_id            TEXT NOT NULL,
    event_type             TEXT NOT NULL,
    serialized_event       TEXT NOT NULL,
    publication_date       TIMESTAMP WITH TIME ZONE NOT NULL,
    completion_date        TIMESTAMP WITH TIME ZONE,
    status                 TEXT,
    completion_attempts    INT,
    last_resubmission_date TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (id)
);
CREATE INDEX event_publication_serialized_event_hash_idx ON event_publication USING hash (serialized_event);
CREATE INDEX event_publication_by_completion_date_idx ON event_publication (completion_date);
-- Not part of Spring Modulith's schema: backs the homeservice.events.abandoned gauge.
CREATE INDEX event_publication_abandoned_idx ON event_publication (id) WHERE status = 'ABANDONED';
-- Failed publications waiting for resubmission, for the homeservice.events.failed gauge.
CREATE INDEX event_publication_failed_idx ON event_publication (publication_date) WHERE status = 'FAILED';

-- Idempotent consumers: one row per (consumer, event) whose side effects have run. The row is
-- inserted in the consumer's transaction, so it commits together with the side effects or not at
-- all, and a redelivered event finds it and is skipped.
CREATE TABLE shared_processed_event
(
    consumer     TEXT                     NOT NULL,
    event_id     UUID                     NOT NULL,
    processed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (consumer, event_id)
);
CREATE INDEX shared_processed_event_processed_at_idx ON shared_processed_event (processed_at);
