-- File metadata for private object storage (shared.storage, task P0.16; Design §15.5, §16).
-- The content lives in a private bucket under storage_key. This table holds no personal data:
-- owner_type and owner_id point at the owning record, and storage_key is random.
-- Market-scoped like every business table (AGENTS.md section 6).
CREATE TABLE stored_files (
    id              uuid         PRIMARY KEY,
    market_id       uuid         NOT NULL REFERENCES markets (id),
    owner_type      varchar(64)  NOT NULL CHECK (owner_type ~ '^[a-z][a-z0-9_]{0,63}$'),
    owner_id        uuid         NOT NULL,
    purpose         varchar(64)  NOT NULL,
    classification  varchar(32)  NOT NULL
                    CHECK (classification IN ('NORMAL', 'SENSITIVE', 'CHILD_OR_ELDERLY')),
    status          varchar(16)  NOT NULL
                    CHECK (status IN ('PENDING', 'AVAILABLE', 'DELETING', 'REJECTED', 'DELETED')),
    -- While PENDING: the declared type and size. Once AVAILABLE: detected from the bytes.
    content_type    varchar(100) NOT NULL,
    size_bytes      bigint       NOT NULL CHECK (size_bytes > 0),
    -- Lower-case hex SHA-256: declared by the client while PENDING (and signed into the upload
    -- URL), verified against the content once AVAILABLE.
    checksum_sha256 varchar(64)  CHECK (checksum_sha256 ~ '^[0-9a-f]{64}$'),
    storage_key     varchar(200) NOT NULL UNIQUE,
    retention_until timestamptz  NOT NULL,
    deleted_at      timestamptz,
    -- Retention job bookkeeping: failed attempts back off so they don't block other files.
    purge_attempts        integer     NOT NULL DEFAULT 0 CHECK (purge_attempts >= 0),
    next_purge_attempt_at timestamptz,
    version         bigint       NOT NULL,
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL,
    CONSTRAINT stored_files_available_is_validated
        CHECK (status <> 'AVAILABLE' OR checksum_sha256 IS NOT NULL),
    CONSTRAINT stored_files_gone_has_deleted_at
        CHECK ((status IN ('REJECTED', 'DELETED')) = (deleted_at IS NOT NULL)),
    CONSTRAINT stored_files_retention_after_creation
        CHECK (retention_until > created_at)
);

-- The owning record's files, within a market.
CREATE INDEX stored_files_owner_idx ON stored_files (market_id, owner_type, owner_id);

-- The retention job, per market: files not yet deleted, by retention date.
CREATE INDEX stored_files_retention_idx ON stored_files (market_id, retention_until) WHERE deleted_at IS NULL;

-- The retention job, per market: abandoned presigned uploads.
CREATE INDEX stored_files_pending_idx ON stored_files (market_id, created_at) WHERE status = 'PENDING';
