-- Uganda's texts of the payment reminder before an invoice's due date (Plan P1.R1, Design §6.3), as
-- for Ethiopia (V20270102_0601): notification type billing.payment-reminder, arguments reference,
-- invoiceNumber, amount, currency, dueDate and dueTime. Uganda's only market language is English.

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2d086-5848-7d70-929e-c2c8ef9085df', '01a2a257-e901-71c7-8714-5553c9e209db',
     'billing.payment-reminder', 'SMS', 'en', 1, NULL,
     'Payment reminder: {amount} {currency} for {reference} (invoice {invoiceNumber}) is due on {dueDate} at {dueTime}. You can pay in the app or on the website.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-5849-79dd-896b-205fe44f2ae8', '01a2a257-e901-71c7-8714-5553c9e209db',
     'billing.payment-reminder', 'IN_APP', 'en', 1, 'Payment due soon',
     'Payment reminder: {amount} {currency} for {reference} (invoice {invoiceNumber}) is due on {dueDate} at {dueTime}. You can pay in the app or on the website.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
