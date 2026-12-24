-- Ethiopia, the launch market (Design §13.2): ETB, Amharic and English, Africa/Addis_Ababa.
-- Afaan Oromo and Tigrinya come next (§13.2) and are added to market_languages when they launch.
-- IDs are fixed UUIDv7 values so that every environment has the same market and city IDs.

INSERT INTO markets (id, code, name, default_currency_code, time_zone, active, version, created_at, updated_at)
VALUES ('01a2a257-e900-707e-b680-b0b449442485', 'ET', 'Ethiopia', 'ETB', 'Africa/Addis_Ababa', true, 0,
        '2026-12-23T10:00:00Z', '2026-12-23T10:00:00Z');

INSERT INTO market_languages (market_id, language_code) VALUES
    ('01a2a257-e900-707e-b680-b0b449442485', 'am'),
    ('01a2a257-e900-707e-b680-b0b449442485', 'en');

INSERT INTO cities (id, market_id, name, time_zone, active, version, created_at, updated_at)
VALUES ('01a2a257-e902-720c-ae6b-21560f08ddbf', '01a2a257-e900-707e-b680-b0b449442485', 'Addis Ababa',
        'Africa/Addis_Ababa', true, 0, '2026-12-23T10:00:00Z', '2026-12-23T10:00:00Z');
