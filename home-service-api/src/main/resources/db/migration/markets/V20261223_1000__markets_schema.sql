-- Market configuration schema (Design §13.1, §15.9).
--
-- currencies, languages and markets are platform-wide reference data: they have no market_id, and
-- other modules' tables may reference them by foreign key (for example a money column's currency).
-- cities is market-scoped like every business table: market_id plus the BaseEntity columns.

-- ISO 4217 currencies. exponent is the number of decimal places (ETB 2, UGX 0), read by Money.
CREATE TABLE currencies (
    code     char(3)  PRIMARY KEY CHECK (code ~ '^[A-Z]{3}$'),
    exponent integer  NOT NULL CHECK (exponent BETWEEN 0 AND 4),
    name     text     NOT NULL
);

-- Languages by BCP 47 tag, with their ISO 15924 script (Ethiopic for Amharic and Tigrinya).
CREATE TABLE languages (
    code   varchar(35) PRIMARY KEY,
    name   text        NOT NULL,
    script char(4)     NOT NULL CHECK (script ~ '^[A-Z][a-z]{3}$')
);

-- Markets (countries) by ISO 3166-1 alpha-2 code. time_zone is an IANA zone name.
CREATE TABLE markets (
    id                    uuid        PRIMARY KEY,
    code                  char(2)     NOT NULL UNIQUE CHECK (code ~ '^[A-Z]{2}$'),
    name                  text        NOT NULL,
    default_currency_code char(3)     NOT NULL REFERENCES currencies (code),
    time_zone             text        NOT NULL,
    active                boolean     NOT NULL,
    version               bigint      NOT NULL,
    created_at            timestamptz NOT NULL,
    updated_at            timestamptz NOT NULL
);

CREATE TABLE market_languages (
    market_id     uuid        NOT NULL REFERENCES markets (id),
    language_code varchar(35) NOT NULL REFERENCES languages (code),
    PRIMARY KEY (market_id, language_code)
);

-- Cities a market serves. P0.13 adds coverage zones.
CREATE TABLE cities (
    id         uuid        PRIMARY KEY,
    market_id  uuid        NOT NULL REFERENCES markets (id),
    name       text        NOT NULL,
    time_zone  text        NOT NULL,
    active     boolean     NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    UNIQUE (market_id, name)
);
