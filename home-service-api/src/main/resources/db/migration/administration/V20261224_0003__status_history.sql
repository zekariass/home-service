-- Status history (Design §8.5, §15.5): one row per status transition of any record, stored
-- separately from the record's current-status field. Rows are written only through the
-- administration module's StatusHistory API, inside the transaction that changes the status.
--
-- The table is append-only. The triggers below reject UPDATE, DELETE and TRUNCATE for every
-- role, including the table owner. Deployments should also grant the application role only
-- SELECT and INSERT on it (follow-up for the deployment task); a superuser can still disable
-- triggers, which the audit log's hash chain is there to detect for audited actions.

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
    -- Recording order. Timelines are listed in this order, and the next transition of a record
    -- must start from the status of its last row.
    entry_no        bigint      GENERATED ALWAYS AS IDENTITY UNIQUE,
    market_id       uuid        NOT NULL,
    -- The kind of record, for example booking.request, and its ID.
    record_type     text        NOT NULL,
    record_id       uuid        NOT NULL,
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
    recorded_at     timestamptz NOT NULL
);

CREATE INDEX status_history_record_idx ON status_history (market_id, record_type, record_id, entry_no);

CREATE TRIGGER status_history_append_only
    BEFORE UPDATE OR DELETE ON status_history
    FOR EACH ROW EXECUTE FUNCTION administration_reject_change();

CREATE TRIGGER status_history_no_truncate
    BEFORE TRUNCATE ON status_history
    FOR EACH STATEMENT EXECUTE FUNCTION administration_reject_change();
