-- Uganda's provider configuration (Plan P1.B1). ILLUSTRATIVE (Design §5.2):
-- OPEN-QUESTION (P1.B0-C, Q6; https://github.com/zekariass/home-service/pull/44): the expiry
-- warning window, 30 days from Plan P1.B1 and Design §8.3. Uganda has no catalogue yet (no risk
-- tiers or categories), so it has no requirement sets and no skills; they are added with its
-- catalogue (OPEN-QUESTION Q4, Q8). Until then no Ugandan provider can be activated or eligible.

INSERT INTO provider_settings (id, market_id, document_expiry_warning_days, document_expiry_warning_days_illustrative,
                               version, created_at, updated_at)
VALUES ('01a2acdb-8f80-7101-9a00-6c2f7d3e1b01', '01a2a257-e901-71c7-8714-5553c9e209db', 30, true, 0,
        '2026-12-25T11:00:00Z', '2026-12-25T11:00:00Z');
