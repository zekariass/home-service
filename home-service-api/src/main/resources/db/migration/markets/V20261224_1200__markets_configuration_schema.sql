-- Market configuration, full (Plan P0.13; Design §13.1, §13.2, §13.4, §15.4).
--
-- Every table here is market-scoped: market_id plus the BaseEntity columns (id, version,
-- created_at, updated_at). The *_names, *_labels and public_holiday_dates tables are value
-- collections of their owner row (JPA element collections): they hold no market_id of their own,
-- are only ever read and written through their owner, and are deleted with it.
--
-- Rows that belong to a city must belong to the city's market. cities came from P0.05's merged
-- migration, so its (id, market_id) key for composite foreign keys is added here.
ALTER TABLE cities ADD CONSTRAINT cities_id_market_id_key UNIQUE (id, market_id);

-- Translated names: one row per language. `needs_review` is true for AI-written text until a
-- native speaker has checked it (AGENTS.md section 7).

CREATE TABLE city_names (
    city_id       uuid        NOT NULL REFERENCES cities (id) ON DELETE CASCADE,
    language_code varchar(35) NOT NULL REFERENCES languages (code),
    name          text        NOT NULL,
    needs_review  boolean     NOT NULL,
    PRIMARY KEY (city_id, language_code)
);

-- Sub-cities (kifle ketema) of a city (Design §13.2). The same level is a division in Kampala
-- (Design §13.3). Woredas are free text in the address for now.
CREATE TABLE sub_cities (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    city_id    uuid        NOT NULL,
    name       text        NOT NULL,
    active     boolean     NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (city_id, name),
    FOREIGN KEY (city_id, market_id) REFERENCES cities (id, market_id)
);
CREATE INDEX sub_cities_market_city ON sub_cities (market_id, city_id);

CREATE TABLE sub_city_names (
    sub_city_id   uuid        NOT NULL REFERENCES sub_cities (id) ON DELETE CASCADE,
    language_code varchar(35) NOT NULL REFERENCES languages (code),
    name          text        NOT NULL,
    needs_review  boolean     NOT NULL,
    PRIMARY KEY (sub_city_id, language_code)
);

-- Coverage zones: the service areas of a city, as PostGIS polygons (Design §13.4 item 5, §15.4).
-- WGS 84 (SRID 4326) geometry, not geography: a zone's edges are straight lines in longitude and
-- latitude, exactly as operations draw them on a map. (Geography edges would be geodesics, which
-- bow away from the drawn line, so a point on a drawn edge could fall outside.) A point on the
-- boundary counts as inside (ST_Covers). Areas and distances in metres cast to geography.
-- `illustrative` marks seed zones that are not real operating areas.
CREATE TABLE coverage_zones (
    id           uuid                         PRIMARY KEY,
    market_id    uuid                         NOT NULL REFERENCES markets (id),
    city_id      uuid                         NOT NULL,
    name         text                         NOT NULL,
    boundary     geometry(MultiPolygon, 4326) NOT NULL CHECK (ST_IsValid(boundary)),
    illustrative boolean                      NOT NULL,
    active       boolean                      NOT NULL,
    version      bigint                       NOT NULL,
    created_at   timestamptz                  NOT NULL,
    updated_at   timestamptz                  NOT NULL,
    UNIQUE (city_id, name),
    FOREIGN KEY (city_id, market_id) REFERENCES cities (id, market_id)
);
CREATE INDEX coverage_zones_market ON coverage_zones (market_id);
CREATE INDEX coverage_zones_boundary ON coverage_zones USING gist (boundary);

CREATE TABLE coverage_zone_names (
    coverage_zone_id uuid        NOT NULL REFERENCES coverage_zones (id) ON DELETE CASCADE,
    language_code    varchar(35) NOT NULL REFERENCES languages (code),
    name             text        NOT NULL,
    needs_review     boolean     NOT NULL,
    PRIMARY KEY (coverage_zone_id, language_code)
);

-- The address schema of a market: its address fields, in display order (Design §13.2, §13.3).
-- input_type: LOCATION is the map pin ("latitude,longitude"), CITY and SUB_CITY hold the ID of a
-- city or sub-city of the market, TEXT is free text of at most max_length characters.
CREATE TABLE address_fields (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    field_key  varchar(40) NOT NULL CHECK (field_key ~ '^[a-z][a-z0-9_]*$'),
    input_type varchar(20) NOT NULL CHECK (input_type IN ('LOCATION', 'CITY', 'SUB_CITY', 'TEXT')),
    sort_order integer     NOT NULL CHECK (sort_order > 0),
    required   boolean     NOT NULL,
    max_length integer     CHECK (max_length > 0),
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (market_id, field_key),
    UNIQUE (market_id, sort_order),
    CHECK ((input_type = 'TEXT') = (max_length IS NOT NULL))
);

CREATE TABLE address_field_labels (
    address_field_id uuid        NOT NULL REFERENCES address_fields (id) ON DELETE CASCADE,
    language_code    varchar(35) NOT NULL REFERENCES languages (code),
    name             text        NOT NULL,
    needs_review     boolean     NOT NULL,
    PRIMARY KEY (address_field_id, language_code)
);

-- Identity document types a market accepts (Design §13.1, §13.2). Verification methods per type
-- (for example Fayda eKYC "where permitted") are not modelled yet.
CREATE TABLE id_types (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    code       varchar(40) NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    sort_order integer     NOT NULL CHECK (sort_order > 0),
    active     boolean     NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (market_id, code)
);

CREATE TABLE id_type_names (
    id_type_id    uuid        NOT NULL REFERENCES id_types (id) ON DELETE CASCADE,
    language_code varchar(35) NOT NULL REFERENCES languages (code),
    name          text        NOT NULL,
    needs_review  boolean     NOT NULL,
    PRIMARY KEY (id_type_id, language_code)
);

-- Public holidays (Design §13.1, §13.2, §8.3). A holiday's date follows one rule:
--   GREGORIAN_FIXED  the same Gregorian month and day every year (rule_month, rule_day);
--   ETHIOPIAN_FIXED  the same Ethiopian-calendar month (1 Meskerem to 13 Pagume) and day, converted
--                    with shared.calendar.EthiopianDate;
-- A fixed rule must name a day that exists in some year: a mistyped rule is rejected here rather
-- than silently never occurring. Only 29 February and Pagume 6 are skipped in the years without
-- them.
--   ANNOUNCED        dates that move (Orthodox Easter, the Islamic holidays) or whose observance is
--                    announced: administrators enter each year's dates in public_holiday_dates.
-- A holiday closes the whole local day for business-time calculations.
CREATE TABLE public_holidays (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    code       varchar(40) NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    date_rule  varchar(20) NOT NULL CHECK (date_rule IN ('GREGORIAN_FIXED', 'ETHIOPIAN_FIXED', 'ANNOUNCED')),
    rule_month integer     CHECK (rule_month BETWEEN 1 AND 13),
    rule_day   integer     CHECK (rule_day BETWEEN 1 AND 31),
    active     boolean     NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (market_id, code),
    CHECK ((date_rule = 'ANNOUNCED') = (rule_month IS NULL)),
    CHECK ((rule_month IS NULL) = (rule_day IS NULL)),
    CHECK (rule_day IS NULL OR rule_day >= 1),
    CHECK (date_rule <> 'ETHIOPIAN_FIXED'
           OR rule_day <= CASE WHEN rule_month = 13 THEN 6 ELSE 30 END),
    CHECK (date_rule <> 'GREGORIAN_FIXED'
           OR (rule_month <= 12
               AND rule_day <= CASE WHEN rule_month = 2 THEN 29
                                    WHEN rule_month IN (4, 6, 9, 11) THEN 30
                                    ELSE 31 END))
);

CREATE TABLE public_holiday_names (
    public_holiday_id uuid        NOT NULL REFERENCES public_holidays (id) ON DELETE CASCADE,
    language_code     varchar(35) NOT NULL REFERENCES languages (code),
    name              text        NOT NULL,
    needs_review      boolean     NOT NULL,
    PRIMARY KEY (public_holiday_id, language_code)
);

-- The announced dates of ANNOUNCED holidays, entered by administrators each year.
CREATE TABLE public_holiday_dates (
    public_holiday_id uuid NOT NULL REFERENCES public_holidays (id) ON DELETE CASCADE,
    observed_on       date NOT NULL,
    PRIMARY KEY (public_holiday_id, observed_on)
);

-- Weekly business hours of a market, in the market's IANA time zone (Design §8.3, §13.1).
-- day_of_week is ISO 8601 (1 Monday to 7 Sunday). A day may have several intervals (for example
-- around a lunch break); a day without rows is closed. Intervals end before midnight.
CREATE TABLE business_hours (
    id           uuid        PRIMARY KEY,
    market_id    uuid        NOT NULL REFERENCES markets (id),
    day_of_week  integer     NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    opens_at     time        NOT NULL,
    closes_at    time        NOT NULL CHECK (closes_at < '24:00'),
    illustrative boolean     NOT NULL,
    version      bigint      NOT NULL,
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    UNIQUE (market_id, day_of_week, opens_at),
    CHECK (opens_at < closes_at)
);

-- Legal documents (terms, privacy notice, provider agreement) by version and language
-- (Design §13.1, §13.4 item 12). A version takes effect at effective_from; the current version of a
-- type is the highest one already in effect. Published texts are never edited: a change is a new
-- document_version.
CREATE TABLE legal_documents (
    id               uuid        PRIMARY KEY,
    market_id        uuid        NOT NULL REFERENCES markets (id),
    document_type    varchar(30) NOT NULL CHECK (document_type IN ('TERMS', 'PRIVACY_NOTICE', 'PROVIDER_AGREEMENT')),
    document_version integer     NOT NULL CHECK (document_version > 0),
    language_code    varchar(35) NOT NULL REFERENCES languages (code),
    title            text        NOT NULL,
    body             text        NOT NULL,
    effective_from   timestamptz NOT NULL,
    version          bigint      NOT NULL,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL,
    UNIQUE (market_id, document_type, document_version, language_code)
);
