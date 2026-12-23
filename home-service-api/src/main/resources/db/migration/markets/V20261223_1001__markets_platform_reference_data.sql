-- Platform reference data: currencies and languages (Design §10.6, §13.2, §13.3).
-- Names are English reference labels; clients show translated names keyed by code.

INSERT INTO currencies (code, exponent, name) VALUES
    ('ETB', 2, 'Ethiopian Birr'),
    ('UGX', 0, 'Ugandan Shilling'),
    ('USD', 2, 'US Dollar');

INSERT INTO languages (code, name, script) VALUES
    ('am', 'Amharic', 'Ethi'),
    ('en', 'English', 'Latn'),
    ('om', 'Afaan Oromo', 'Latn'),
    ('ti', 'Tigrinya', 'Ethi'),
    ('lg', 'Luganda', 'Latn'),
    ('sw', 'Swahili', 'Latn');
