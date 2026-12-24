-- Status history (Design §8.5, §15.5): one row per status transition of any record, stored
-- separately from the record's current-status field. Rows are written only through the
-- administration module's StatusHistory API, inside the transaction that changes the status.
--
-- The table is append-only. The triggers below reject UPDATE, DELETE and TRUNCATE for every
-- role, including the table owner. Deployments should also grant the application role only
-- SELECT and INSERT on it (follow-up for the deployment task); a superuser can still disable
-- triggers, which the audit log's hash chain is there to detect for audited actions.
-- A future retention, erasure or backfill job that must change rows has to run as the table
-- owner with ALTER TABLE ... DISABLE TRIGGER inside its own reviewed migration or job, and
-- enable it again in the same transaction. Flyway clean (tests and local resets only) drops the
-- tables, which no trigger blocks.

-- Shared by the administration module's append-only tables.
CREATE FUNCTION administration_reject_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TABLE status_history (
    id              uuid        PRIMARY KEY DEFAULT uuidv7(),
    market_id       uuid        NOT NULL,
    -- The kind of record, for example booking.request, and its ID.
    record_type     text        NOT NULL,
    record_id       uuid        NOT NULL,
    -- Position in the record's history: 1 for its first status, then 2, 3, ... Timelines are
    -- listed in this order, and the next transition must start from the last row's new_status.
    -- The unique constraint below makes the second of two concurrent transitions from the same
    -- status fail instead of both being recorded.
    record_seq      bigint      NOT NULL CHECK (record_seq > 0),
    -- NULL only for the first status of a new record.
    previous_status text,
    new_status      text        NOT NULL,
    event           text        NOT NULL,
    actor_type      text        NOT NULL
        CHECK (actor_type IN ('CUSTOMER', 'PROVIDER', 'STAFF', 'SYSTEM', 'GATEWAY')),
    actor_id        text        NOT NULL,
    -- Source or channel, for example admin-console or gateway-webhook.
    source          text        NOT NULL,
    reason          text,
    correlation_id  text,
    -- When the transition happened, and when it was recorded (both UTC).
    occurred_at     timestamptz NOT NULL,
    recorded_at     timestamptz NOT NULL,
    CONSTRAINT status_history_record_position UNIQUE (market_id, record_type, record_id, record_seq),
    -- Only the first status of a record has no previous status.
    CONSTRAINT status_history_first_has_no_previous
        CHECK ((record_seq = 1) = (previous_status IS NULL))
);

CREATE TRIGGER status_history_append_only
    BEFORE UPDATE OR DELETE ON status_history
    FOR EACH ROW EXECUTE FUNCTION administration_reject_change();

CREATE TRIGGER status_history_no_truncate
    BEFORE TRUNCATE ON status_history
    FOR EACH STATEMENT EXECUTE FUNCTION administration_reject_change();
