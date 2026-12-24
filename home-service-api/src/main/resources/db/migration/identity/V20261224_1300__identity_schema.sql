-- Identity and access schema (Design §15.10, §9.2, §16).
--
-- Customer and provider identity (accounts, OTP challenges, sessions and refresh tokens) is
-- market-scoped like every business table. Staff identity is kept separate (§15.10): staff users
-- and role definitions are platform-wide, because one person can work in several markets, and
-- what they may do is granted per market by role assignments, which are market-scoped.
--
-- Secrets are never stored: OTP codes are kept as an HMAC and refresh tokens as a SHA-256 hash.
--
-- A child row is always in its parent's market: references between market-scoped tables are
-- composite (id, market_id) foreign keys, as in the markets module.
--
-- OPEN-QUESTION: https://github.com/zekariass/home-service/issues/16 (question 8). OTP challenges
-- and guards keep phone numbers, and nothing purges them yet; the retention period is not in the
-- design (§16). A purge job on P0.10 timers follows once it is decided.

-- A customer's or provider's account. A person who is both has one account of each type.
CREATE TABLE user_accounts (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    account_type varchar(16) NOT NULL CHECK (account_type IN ('CUSTOMER', 'PROVIDER')),
    phone_number varchar(16) NOT NULL CHECK (phone_number ~ '^\+[1-9][0-9]{7,14}$'),
    status       varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    UNIQUE (market_id, account_type, phone_number),
    UNIQUE (id, market_id)
);

-- A one-time code sent to a phone, for sign-in or for step-up re-verification of an account.
CREATE TABLE otp_challenges (
    id              uuid        PRIMARY KEY,
    market_id       uuid        NOT NULL REFERENCES markets (id),
    phone_number    varchar(16) NOT NULL CHECK (phone_number ~ '^\+[1-9][0-9]{7,14}$'),
    purpose         varchar(16) NOT NULL CHECK (purpose IN ('SIGN_IN', 'STEP_UP')),
    account_type    varchar(16) NOT NULL CHECK (account_type IN ('CUSTOMER', 'PROVIDER')),
    account_id      uuid,
    code_nonce      uuid        NOT NULL UNIQUE,
    code_hash       varchar(64) NOT NULL CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    code_length     integer     NOT NULL CHECK (code_length BETWEEN 4 AND 10),
    language        varchar(3),
    status          varchar(16) NOT NULL CHECK (status IN ('PENDING', 'VERIFIED', 'EXHAUSTED', 'SUPERSEDED')),
    failed_attempts integer     NOT NULL CHECK (failed_attempts >= 0),
    expires_at      timestamptz NOT NULL,
    verified_at     timestamptz,
    version         bigint      NOT NULL,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    CHECK ((status = 'VERIFIED') = (verified_at IS NOT NULL)),
    CHECK ((purpose = 'STEP_UP') = (account_id IS NOT NULL)),
    FOREIGN KEY (account_id, market_id) REFERENCES user_accounts (id, market_id)
);

CREATE INDEX otp_challenges_by_phone ON otp_challenges (market_id, phone_number, created_at);

-- Brute-force protection for one phone: failed attempts in the current window and the lock.
-- Every verification for the phone locks this row, so attempts on one phone are serialised.
CREATE TABLE otp_guards (
    id                        uuid        PRIMARY KEY,
    market_id                 uuid        NOT NULL REFERENCES markets (id),
    phone_number              varchar(16) NOT NULL CHECK (phone_number ~ '^\+[1-9][0-9]{7,14}$'),
    failed_attempts           integer     NOT NULL CHECK (failed_attempts >= 0),
    failure_window_started_at timestamptz,
    locked_until              timestamptz,
    version                   bigint      NOT NULL,
    created_at                timestamptz NOT NULL,
    updated_at                timestamptz NOT NULL,
    UNIQUE (market_id, phone_number)
);

-- A signed-in device: the family of rotating refresh tokens. Revoking it ends every token in it.
-- authenticated_at is the last time the user proved who they are (sign-in or step-up).
CREATE TABLE user_sessions (
    id                uuid         PRIMARY KEY,
    market_id         uuid         NOT NULL REFERENCES markets (id),
    account_id        uuid         NOT NULL,
    device_id         varchar(128) NOT NULL,
    status            varchar(16)  NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    revocation_reason varchar(32)  CHECK (revocation_reason IN
                          ('SIGNED_OUT', 'REFRESH_TOKEN_REUSED', 'DEVICE_MISMATCH', 'REPLACED', 'ACCOUNT_DISABLED')),
    revoked_at        timestamptz,
    authenticated_at  timestamptz  NOT NULL,
    expires_at        timestamptz  NOT NULL,
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL)),
    CHECK ((status = 'REVOKED') = (revocation_reason IS NOT NULL)),
    UNIQUE (id, market_id),
    FOREIGN KEY (account_id, market_id) REFERENCES user_accounts (id, market_id)
);

CREATE INDEX user_sessions_active_by_device ON user_sessions (account_id, device_id) WHERE status = 'ACTIVE';

-- Single-use refresh tokens. USED means rotated: presenting a USED token again revokes the session.
CREATE TABLE refresh_tokens (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    session_id uuid        NOT NULL,
    token_hash varchar(64) NOT NULL UNIQUE CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    status     varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'USED', 'REVOKED')),
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CHECK ((status = 'USED') = (used_at IS NOT NULL)),
    FOREIGN KEY (session_id, market_id) REFERENCES user_sessions (id, market_id)
);

CREATE INDEX refresh_tokens_by_session ON refresh_tokens (session_id);

-- Staff users, platform-wide. They sign in through the staff identity provider (open decision D5),
-- identified there by external_subject. No personal data is kept here.
CREATE TABLE staff_users (
    id                uuid         PRIMARY KEY,
    identity_provider varchar(255) NOT NULL,
    external_subject  varchar(255) NOT NULL,
    status            varchar(16)  NOT NULL CHECK (status IN ('ACTIVE', 'DISABLED')),
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    UNIQUE (identity_provider, external_subject)
);

-- Staff roles and the permissions they grant, platform-wide (Design §9.2). No roles are seeded:
-- the permissions of the design's illustrative roles are an open question.
CREATE TABLE staff_roles (
    id         uuid        PRIMARY KEY,
    code       varchar(64) NOT NULL UNIQUE CHECK (code ~ '^[a-z][a-z0-9-]*$'),
    name       text        NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);

CREATE TABLE staff_role_permissions (
    role_id    uuid         NOT NULL REFERENCES staff_roles (id) ON DELETE CASCADE,
    permission varchar(100) NOT NULL CHECK (permission ~ '^[a-z]+(\.[a-z0-9-]+)+$'),
    PRIMARY KEY (role_id, permission)
);

-- A role granted to a staff user in one market: permissions are limited to a market (§9.2).
CREATE TABLE staff_role_assignments (
    id            uuid        PRIMARY KEY,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    staff_user_id uuid        NOT NULL REFERENCES staff_users (id),
    role_id       uuid        NOT NULL REFERENCES staff_roles (id),
    version       bigint      NOT NULL,
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL,
    UNIQUE (market_id, staff_user_id, role_id)
);

-- Maker-checker approval requests (Design §9.2). The checker is never the maker; the database
-- enforces that as well as the service.
CREATE TABLE approval_requests (
    id                  uuid         PRIMARY KEY,
    market_id           uuid         NOT NULL REFERENCES markets (id),
    action              varchar(100) NOT NULL CHECK (action ~ '^[a-z]+(\.[a-z0-9-]+)+$'),
    subject_type        varchar(64)  NOT NULL,
    subject_id          uuid         NOT NULL,
    summary             varchar(500) NOT NULL,
    required_permission varchar(100) NOT NULL CHECK (required_permission ~ '^[a-z]+(\.[a-z0-9-]+)+$'),
    status              varchar(16)  NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    maker_id            uuid         NOT NULL REFERENCES staff_users (id),
    checker_id          uuid         REFERENCES staff_users (id),
    decided_at          timestamptz,
    decision_reason     varchar(500),
    version             bigint       NOT NULL,
    created_at          timestamptz  NOT NULL,
    updated_at          timestamptz  NOT NULL,
    CHECK (checker_id IS NULL OR checker_id <> maker_id),
    CHECK ((status = 'PENDING') = (checker_id IS NULL)),
    CHECK ((status = 'PENDING') = (decided_at IS NULL))
);

CREATE INDEX approval_requests_pending ON approval_requests (market_id, created_at) WHERE status = 'PENDING';
