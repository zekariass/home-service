-- Uganda's invoice and credit-note number series (Plan P0.26, Design §10.11, §13.3).
--
-- ILLUSTRATIVE (Design §5.2): the prefixes and widths below only make the mechanism usable.
-- OPEN-QUESTION (Plan decision D6, https://github.com/zekariass/home-service/pull/39): the numbering
-- format, gap rules, whether a series restarts each fiscal year, and the e-invoicing format are
-- decided with a tax advisor before live invoices (milestone M4). A change is a new migration that
-- updates these rows forward (numbers already issued are never renumbered).

INSERT INTO billing_number_series (id, market_id, series, prefix, minimum_digits, next_number, version,
                                   created_at, updated_at)
VALUES ('01a2b4f0-9000-7a10-8b00-0a6100000001', '01a2a257-e901-71c7-8714-5553c9e209db', 'INVOICE', 'INV-', 6, 1, 0,
        '2026-12-25T09:00:00Z', '2026-12-25T09:00:00Z'),
       ('01a2b4f0-9000-7a10-8b00-0a6100000002', '01a2a257-e901-71c7-8714-5553c9e209db', 'CREDIT_NOTE', 'CN-', 6, 1, 0,
        '2026-12-25T09:00:00Z', '2026-12-25T09:00:00Z');
