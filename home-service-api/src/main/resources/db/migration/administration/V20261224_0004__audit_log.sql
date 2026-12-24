-- Tamper-evident audit log for high-impact administrative and financial actions (Design §8.5,
-- §9.2, §15.5). Written only through the administration module's AuditLog API.
--
-- Each market has its own hash chain (chain_key = the market ID), and platform-wide actions
-- without a market use the 'platform' chain. Entries of a chain are numbered 1, 2, 3, ... and
-- each stores the previous entry's hash and its own SHA-256 hash over its content, so changing
-- or deleting an entry breaks the chain (AuditLog.verifyChain). Keeping one chain per market
-- means a market's audit history can move to its own deployment intact (Design §15.9).
--
-- Appends to one chain are serialised with a transaction-scoped advisory lock; the unique
-- (chain_key, chain_seq) constraint makes any append that bypassed the lock fail instead of
-- forking the chain. Like status_history, the table is append-only for every role, and the same
-- note on retention, erasure and backfill jobs applies (DISABLE TRIGGER as the table owner).
--
-- Never convert the details column to jsonb, and never re-serialise, reformat or re-encode any
-- hashed column (details, occurred_at, the text columns), including when moving a market to its
-- own deployment: the hashes cover the exact stored text, so any such change breaks every hash
-- in the chain. Copy rows verbatim (for example with COPY) and run AuditLog.verifyChain after.

CREATE TABLE audit_log (
    id             uuid        PRIMARY KEY DEFAULT uuidv7(),
    chain_key      text        NOT NULL,
    chain_seq      bigint      NOT NULL CHECK (chain_seq > 0),
    market_id      uuid,
    actor_type     text        NOT NULL
        CHECK (actor_type IN ('CUSTOMER', 'PROVIDER', 'STAFF', 'SYSTEM', 'GATEWAY')),
    actor_id       text        NOT NULL,
    -- What was done, for example refund.approved, and to which record.
    action         text        NOT NULL,
    target_type    text        NOT NULL,
    target_id      text        NOT NULL,
    -- json (not jsonb) keeps the exact text that was hashed.
    details        json        NOT NULL,
    correlation_id text,
    occurred_at    timestamptz NOT NULL,
    previous_hash  text        NOT NULL,
    entry_hash     text        NOT NULL,
    CONSTRAINT audit_log_chain_position UNIQUE (chain_key, chain_seq),
    CONSTRAINT audit_log_chain_key_matches_market
        CHECK ((market_id IS NULL AND chain_key = 'platform') OR chain_key = market_id::text)
);

CREATE INDEX audit_log_target_idx ON audit_log (target_type, target_id, chain_key, chain_seq);

CREATE TRIGGER audit_log_append_only
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION administration_reject_change();

CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION administration_reject_change();
