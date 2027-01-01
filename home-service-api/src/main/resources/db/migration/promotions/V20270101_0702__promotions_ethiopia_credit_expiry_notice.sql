-- Ethiopia's texts of the service credit expiry reminder (Plan P1.Q1b; promotions.yaml Q17: a
-- reminder before credit expires, sent through the communications module's notification path).
-- Promotions sends the notification type promotions.service-credit-expiring with the arguments
-- amount (the credit left, at the currency's decimals), currency (its ISO 4217 code) and
-- expiryDate (the market-local date it expires on). The Amharic text is AI-written and marked
-- needs_review = true until a native speaker checks it.

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2cde7-e213-7021-87fe-9d9aab1bbe7f', '01a2a257-e900-707e-b680-b0b449442485',
     'promotions.service-credit-expiring', 'SMS', 'en', 1, NULL,
     'Your service credit of {amount} {currency} expires on {expiryDate}. Use it at your next checkout.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2cde7-e214-7e51-96f5-b001e52eda79', '01a2a257-e900-707e-b680-b0b449442485',
     'promotions.service-credit-expiring', 'SMS', 'am', 1, NULL,
     'የ{amount} {currency} የአገልግሎት ክሬዲትዎ {expiryDate} ላይ ያበቃል። በሚቀጥለው ክፍያዎ ይጠቀሙበት።',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2cde7-e215-7b7d-9e3c-2ad5d9dd5d7b', '01a2a257-e900-707e-b680-b0b449442485',
     'promotions.service-credit-expiring', 'IN_APP', 'en', 1, 'Your service credit expires soon',
     'Your service credit of {amount} {currency} expires on {expiryDate}. Use it at your next checkout.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2cde7-e216-79b9-9124-daf776081e0d', '01a2a257-e900-707e-b680-b0b449442485',
     'promotions.service-credit-expiring', 'IN_APP', 'am', 1, 'የአገልግሎት ክሬዲትዎ በቅርቡ ያበቃል',
     'የ{amount} {currency} የአገልግሎት ክሬዲትዎ {expiryDate} ላይ ያበቃል። በሚቀጥለው ክፍያዎ ይጠቀሙበት።',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
