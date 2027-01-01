-- P1.Y1-1: market set-up and go-live (contracts/openapi/modules/markets.yaml, MARKET STATUS,
-- GO-LIVE, MARKET PACK; Design §13.4, §13.5; Plan D16).

-- A market's status is its `active` flag: LIVE when true, DRAFT when false (the public operations
-- already serve only active markets). live_since is set when it goes live and only then.
-- created_by is the staff user who created it in Admin; NULL for a market seeded by a migration.
-- default_language_code is the `general` section's default language.
ALTER TABLE markets
    ADD COLUMN live_since            timestamptz,
    ADD COLUMN created_by            uuid,
    ADD COLUMN default_language_code varchar(35) REFERENCES languages (code);

-- Today's configuration: Ethiopia has been live since it was seeded; Uganda is a DRAFT.
-- Ethiopia's default language is Amharic ("an Amharic-first UI in Ethiopia", Design §7.1); Uganda
-- has English only.
UPDATE markets SET live_since = created_at, default_language_code = 'am'
WHERE id = '01a2a257-e900-707e-b680-b0b449442485';
UPDATE markets SET default_language_code = 'en'
WHERE id = '01a2a257-e901-71c7-8714-5553c9e209db';

ALTER TABLE markets
    ALTER COLUMN default_language_code SET NOT NULL,
    ADD CONSTRAINT markets_live_since_when_live CHECK (active = (live_since IS NOT NULL));

-- The market's languages in display order (the `general` section's order), from 0.
ALTER TABLE market_languages ADD COLUMN position integer;
UPDATE market_languages ml SET position = ordered.position
FROM (SELECT market_id, language_code,
             row_number() OVER (PARTITION BY market_id ORDER BY language_code) - 1 AS position
      FROM market_languages) ordered
WHERE ml.market_id = ordered.market_id AND ml.language_code = ordered.language_code;
ALTER TABLE market_languages
    ALTER COLUMN position SET NOT NULL,
    ADD CONSTRAINT market_languages_position_unique UNIQUE (market_id, position);

-- The default language is one of the market's languages.
ALTER TABLE markets
    ADD CONSTRAINT markets_default_language_enabled
        FOREIGN KEY (id, default_language_code) REFERENCES market_languages (market_id, language_code)
        DEFERRABLE INITIALLY DEFERRED;

-- Market Pack evidence: one record per market and EVIDENCE item (markets.yaml, MARKET PACK,
-- status domain markets.pack-evidence). Created on the first recording; every change is in the
-- status history and the audit log. reference and note never hold personal data.
CREATE TABLE market_pack_evidence (
    id          uuid         PRIMARY KEY,
    market_id   uuid         NOT NULL REFERENCES markets (id),
    item        varchar(64)  NOT NULL CHECK (item ~ '^[A-Z][A-Z_]*$'),
    status      varchar(16)  NOT NULL CHECK (status IN ('MISSING', 'RECORDED', 'NOT_APPLICABLE')),
    reference   varchar(200),
    note        varchar(1000),
    recorded_by uuid,
    recorded_at timestamptz,
    version     bigint       NOT NULL,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    UNIQUE (market_id, item),
    CHECK ((status = 'MISSING') = (reference IS NULL)),
    CHECK ((status = 'MISSING') = (recorded_by IS NULL)),
    CHECK ((status = 'MISSING') = (recorded_at IS NULL))
);

-- Go-live requests (markets.yaml, GO-LIVE; status domain markets.go-live-request). A super admin
-- requests, only the owner account decides (D16). At most one PENDING request per market.
CREATE TABLE go_live_requests (
    id                uuid         PRIMARY KEY,
    market_id         uuid         NOT NULL REFERENCES markets (id),
    status            varchar(16)  NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    requested_by      uuid         NOT NULL,
    requested_at      timestamptz  NOT NULL,
    note              varchar(500),
    pack_fingerprint  char(64)     NOT NULL CHECK (pack_fingerprint ~ '^[0-9a-f]{64}$'),
    decided_by        uuid,
    decided_at        timestamptz,
    decision_reason   varchar(500),
    withdrawn_by      uuid,
    withdrawn_at      timestamptz,
    withdrawal_reason varchar(500),
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    CHECK ((status IN ('APPROVED', 'REJECTED')) = (decided_by IS NOT NULL AND decided_at IS NOT NULL)),
    CHECK ((status = 'WITHDRAWN') = (withdrawn_by IS NOT NULL AND withdrawn_at IS NOT NULL)),
    -- The owner never decides a request the owner account made (D16); the service refuses it first.
    CHECK (decided_by IS NULL OR decided_by <> requested_by)
);

CREATE UNIQUE INDEX go_live_requests_one_pending ON go_live_requests (market_id) WHERE status = 'PENDING';
CREATE INDEX go_live_requests_market_requested ON go_live_requests (market_id, requested_at DESC);

-- Idempotency-Key records of the market set-up operations: one per staff user, operation and key.
-- request_hash is a SHA-256 of the operation's path and body, so a key reused with another request
-- is refused. Inserted in the operation's own transaction, so a refused or failed call keeps no
-- record and its retry runs again. Platform-wide (a market is created by one of these calls).
-- OPEN-QUESTION (P1.Y1-1, Follow-ups): how long they are kept; nothing purges them yet.
CREATE TABLE market_setup_idempotency (
    id              uuid        PRIMARY KEY,
    staff_user_id   uuid        NOT NULL,
    operation       varchar(64) NOT NULL,
    idempotency_key varchar(64) NOT NULL,
    request_hash    char(64)    NOT NULL,
    result_id       uuid        NOT NULL,
    market_id       uuid        NOT NULL REFERENCES markets (id),
    created_at      timestamptz NOT NULL,
    UNIQUE (staff_user_id, operation, idempotency_key)
);
