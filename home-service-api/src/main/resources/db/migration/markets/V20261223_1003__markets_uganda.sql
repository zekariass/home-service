-- Uganda, the first expansion market (Design §13.3): configured but not active. UGX (0 decimals),
-- English at launch (Luganda and Swahili are options for later), Africa/Kampala.

INSERT INTO markets (id, code, name, default_currency_code, time_zone, active, version, created_at, updated_at)
VALUES ('01a2a257-e901-71c7-8714-5553c9e209db', 'UG', 'Uganda', 'UGX', 'Africa/Kampala', false, 0,
        '2026-12-23T10:00:00Z', '2026-12-23T10:00:00Z');

INSERT INTO market_languages (market_id, language_code) VALUES
    ('01a2a257-e901-71c7-8714-5553c9e209db', 'en');

INSERT INTO cities (id, market_id, name, time_zone, active, version, created_at, updated_at)
VALUES ('01a2a257-e903-72f8-b839-5895b816ef90', '01a2a257-e901-71c7-8714-5553c9e209db', 'Kampala',
        'Africa/Kampala', true, 0, '2026-12-23T10:00:00Z', '2026-12-23T10:00:00Z');
