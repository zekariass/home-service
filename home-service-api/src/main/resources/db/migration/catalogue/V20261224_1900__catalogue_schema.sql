-- Service catalogue (Plan P0.21; Design §3, §5.1, §15.2): risk tiers, categories, services, their
-- allowed models, variants, inclusions and exclusions, translations and availability by coverage
-- zone. Service forms are not stored here: they are versioned configuration (config_versions,
-- type catalogue.form, key = the service code), read through the administration module's API.
--
-- Every business table is market-scoped (market_id plus the BaseEntity columns). The *_texts and
-- *_names tables are value collections of their owner row (JPA element collections): no market_id
-- of their own, read and written only through their owner, deleted with it. References between
-- catalogue rows, and to coverage zones, are composite (id, market_id) foreign keys, so a row can
-- only point at a row of its own market.
--
-- Codes are stable identifiers (lower-case words joined by hyphens), never shown to customers:
-- names and descriptions are translations. `needs_review` is true for AI-written text until a
-- native speaker has checked it (AGENTS.md section 7). `illustrative` marks sample rows that are
-- not a real offer.

-- Lets catalogue rows reference a coverage zone of their own market with a composite foreign key,
-- as markets did for cities (V20261224_1200). id is already the primary key, so this adds no
-- constraint on the zones themselves.
ALTER TABLE coverage_zones ADD CONSTRAINT coverage_zones_id_market_id_key UNIQUE (id, market_id);

-- Risk tiers (Design §3.2): each service has one, and it drives provider requirements and
-- workflow. Which checks a tier requires in each market (for example a police clearance "where the
-- market offers one") belongs to provider vetting and is not modelled here.
-- OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/29, "risk tier requirements"):
-- the requirements and workflow each tier implies in each market are not settled by Design §3.2;
-- tiers are data only, with no behaviour.
CREATE TABLE risk_tiers (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    code       varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    sort_order integer     NOT NULL CHECK (sort_order > 0),
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (market_id, code),
    UNIQUE (id, market_id)
);

CREATE TABLE risk_tier_names (
    risk_tier_id  uuid        NOT NULL REFERENCES risk_tiers (id) ON DELETE CASCADE,
    language_code varchar(35) NOT NULL REFERENCES languages (code),
    name          text        NOT NULL CHECK (btrim(name) <> ''),
    needs_review  boolean     NOT NULL,
    PRIMARY KEY (risk_tier_id, language_code)
);

CREATE TABLE service_categories (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    code         varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    sort_order   integer     NOT NULL CHECK (sort_order > 0),
    illustrative boolean     NOT NULL,
    active       boolean     NOT NULL,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    UNIQUE (market_id, code),
    UNIQUE (id, market_id)
);

CREATE TABLE service_category_texts (
    service_category_id uuid        NOT NULL REFERENCES service_categories (id) ON DELETE CASCADE,
    language_code       varchar(35) NOT NULL REFERENCES languages (code),
    name                text        NOT NULL CHECK (btrim(name) <> ''),
    description         text        NOT NULL,
    needs_review        boolean     NOT NULL,
    PRIMARY KEY (service_category_id, language_code)
);

-- A service is also the key of its form versions (config_versions.config_key), so its code never
-- changes.
CREATE TABLE services (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    category_id  uuid        NOT NULL,
    risk_tier_id uuid        NOT NULL,
    code         varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    sort_order   integer     NOT NULL CHECK (sort_order > 0),
    illustrative boolean     NOT NULL,
    active       boolean     NOT NULL,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    UNIQUE (market_id, code),
    UNIQUE (id, market_id),
    FOREIGN KEY (category_id, market_id) REFERENCES service_categories (id, market_id),
    FOREIGN KEY (risk_tier_id, market_id) REFERENCES risk_tiers (id, market_id)
);
CREATE INDEX services_market_category ON services (market_id, category_id);

CREATE TABLE service_texts (
    service_id    uuid        NOT NULL REFERENCES services (id) ON DELETE CASCADE,
    language_code varchar(35) NOT NULL REFERENCES languages (code),
    name          text        NOT NULL CHECK (btrim(name) <> ''),
    description   text        NOT NULL,
    needs_review  boolean     NOT NULL,
    PRIMARY KEY (service_id, language_code)
);

-- The commercial models a service allows (Design §4): at least one, enforced by the application.
CREATE TABLE service_models (
    service_id uuid        NOT NULL REFERENCES services (id) ON DELETE CASCADE,
    model      varchar(20) NOT NULL CHECK (model IN ('ONE_TIME_VISIT', 'RECURRING_PLAN', 'PLACEMENT')),
    PRIMARY KEY (service_id, model)
);

-- Variants of a service, for example deep and regular cleaning (Design §5.1).
CREATE TABLE service_variants (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    service_id uuid        NOT NULL,
    code       varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    sort_order integer     NOT NULL CHECK (sort_order > 0),
    active     boolean     NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (service_id, code),
    UNIQUE (id, service_id),
    FOREIGN KEY (service_id, market_id) REFERENCES services (id, market_id) ON DELETE CASCADE
);
CREATE INDEX service_variants_market_service ON service_variants (market_id, service_id);

CREATE TABLE service_variant_texts (
    service_variant_id uuid        NOT NULL REFERENCES service_variants (id) ON DELETE CASCADE,
    language_code      varchar(35) NOT NULL REFERENCES languages (code),
    name               text        NOT NULL CHECK (btrim(name) <> ''),
    description        text        NOT NULL,
    needs_review       boolean     NOT NULL,
    PRIMARY KEY (service_variant_id, language_code)
);

-- What a service includes or excludes, as shown to customers (Design §5.1, §5.4: "the customer
-- always sees ... what is excluded"). variant_id NULL means every variant of the service; a
-- variant's items come in addition to the service's. Add-ons with a charge are form options and
-- pricing rules, not scope items.
-- OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/29, "scope items"):
-- whether an exclusion means more than what the customer is shown (for example in disputes or
-- provider instructions) is not settled; items are display data.
CREATE TABLE service_scope_items (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    service_id uuid        NOT NULL,
    variant_id uuid,
    kind       varchar(10) NOT NULL CHECK (kind IN ('INCLUDED', 'EXCLUDED')),
    code       varchar(60) NOT NULL CHECK (code ~ '^[a-z][a-z0-9]*(-[a-z0-9]+)*$'),
    sort_order integer     NOT NULL CHECK (sort_order > 0),
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    FOREIGN KEY (service_id, market_id) REFERENCES services (id, market_id) ON DELETE CASCADE,
    -- A variant's item belongs to that variant's own service.
    FOREIGN KEY (variant_id, service_id) REFERENCES service_variants (id, service_id) ON DELETE CASCADE
);
-- Codes are unique per service and variant (NULL variant counted as one value).
CREATE UNIQUE INDEX service_scope_items_code
    ON service_scope_items (service_id, coalesce(variant_id, '00000000-0000-0000-0000-000000000000'::uuid), code);
CREATE INDEX service_scope_items_market_service ON service_scope_items (market_id, service_id);

CREATE TABLE service_scope_item_names (
    service_scope_item_id uuid        NOT NULL REFERENCES service_scope_items (id) ON DELETE CASCADE,
    language_code         varchar(35) NOT NULL REFERENCES languages (code),
    name                  text        NOT NULL CHECK (btrim(name) <> ''),
    needs_review          boolean     NOT NULL,
    PRIMARY KEY (service_scope_item_id, language_code)
);

-- Availability by coverage zone (Design §5.1): a service is offered in exactly the zones listed
-- here, and nowhere when none are. The market is the country; a zone belongs to one city.
CREATE TABLE service_zones (
    id               uuid        PRIMARY KEY,
    market_id        uuid        NOT NULL REFERENCES markets (id),
    service_id       uuid        NOT NULL,
    coverage_zone_id uuid        NOT NULL,
    version          bigint      NOT NULL,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    UNIQUE (service_id, coverage_zone_id),
    FOREIGN KEY (service_id, market_id) REFERENCES services (id, market_id) ON DELETE CASCADE,
    FOREIGN KEY (coverage_zone_id, market_id) REFERENCES coverage_zones (id, market_id)
);
CREATE INDEX service_zones_market_zone ON service_zones (market_id, coverage_zone_id);
