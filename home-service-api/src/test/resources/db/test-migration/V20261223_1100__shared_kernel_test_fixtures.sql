-- Test-only table for the shared kernel's persistence tests (PricedTestItem). It follows the
-- conventions every market-scoped table uses: MarketScopedEntity's columns, a Money attribute as
-- <name>_amount numeric(19,4) plus <name>_currency char(3), and a customer-facing reference that
-- is unique per market.
CREATE TABLE test_priced_items (
    id             uuid          PRIMARY KEY,
    market_id      uuid          NOT NULL REFERENCES markets (id),
    reference      varchar(16)   NOT NULL,
    label          text          NOT NULL,
    price_amount   numeric(19,4) NOT NULL,
    price_currency char(3)       NOT NULL REFERENCES currencies (code),
    version        bigint        NOT NULL,
    created_at     timestamptz   NOT NULL,
    updated_at     timestamptz   NOT NULL,
    UNIQUE (market_id, reference)
);
