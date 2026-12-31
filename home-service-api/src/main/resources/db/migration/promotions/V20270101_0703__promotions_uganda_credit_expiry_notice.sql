-- Uganda's texts of the service credit expiry reminder (Plan P1.Q1b; promotions.yaml Q17), as for
-- Ethiopia (V20270101_0702): notification type promotions.service-credit-expiring, arguments
-- amount, currency and expiryDate. Uganda's only market language is English.

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2cde7-e217-73f4-9304-c97ade3adae6', '01a2a257-e901-71c7-8714-5553c9e209db',
     'promotions.service-credit-expiring', 'SMS', 'en', 1, NULL,
     'Your service credit of {amount} {currency} expires on {expiryDate}. Use it at your next checkout.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2cde7-e218-7490-bdbc-5b598e8d52d1', '01a2a257-e901-71c7-8714-5553c9e209db',
     'promotions.service-credit-expiring', 'IN_APP', 'en', 1, 'Your service credit expires soon',
     'Your service credit of {amount} {currency} expires on {expiryDate}. Use it at your next checkout.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
