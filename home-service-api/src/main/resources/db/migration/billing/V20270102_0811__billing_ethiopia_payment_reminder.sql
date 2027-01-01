-- Ethiopia's texts of the payment reminder before an invoice's due date (Plan P1.R1, Design §6.3:
-- "configurable reminders before each cycle's payment is due", sent through the communications
-- module). Billing sends the notification type billing.payment-reminder to the payer with the
-- arguments reference (the agreement's reference, for example PL-7K3M-9QXC), invoiceNumber, amount
-- (what is still owed, at the currency's decimals), currency (its ISO 4217 code), and dueDate and
-- dueTime (local to the service location), and paymentLink (a signed payment link for this invoice
-- only, expiring when its grace period ends). The Amharic text is AI-written and marked
-- needs_review = true until a native speaker checks it.

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2d086-5844-72e7-b977-76d964bd1ba7', '01a2a257-e900-707e-b680-b0b449442485',
     'billing.payment-reminder', 'SMS', 'en', 1, NULL,
     'Payment reminder: {amount} {currency} for {reference} (invoice {invoiceNumber}) is due on {dueDate} at {dueTime}. Pay here: {paymentLink}',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-5845-7be4-8918-0f2fb1e7d2c1', '01a2a257-e900-707e-b680-b0b449442485',
     'billing.payment-reminder', 'SMS', 'am', 1, NULL,
     'የክፍያ ማስታወሻ፦ ለ{reference} (የሂሳብ መጠየቂያ {invoiceNumber}) {amount} {currency} እስከ {dueDate} {dueTime} መከፈል አለበት። እዚህ ይክፈሉ፦ {paymentLink}',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-5846-70a7-946a-50bbff68b5c4', '01a2a257-e900-707e-b680-b0b449442485',
     'billing.payment-reminder', 'IN_APP', 'en', 1, 'Payment due soon',
     'Payment reminder: {amount} {currency} for {reference} (invoice {invoiceNumber}) is due on {dueDate} at {dueTime}. Pay here: {paymentLink}',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-5847-742f-99bd-714dee84934c', '01a2a257-e900-707e-b680-b0b449442485',
     'billing.payment-reminder', 'IN_APP', 'am', 1, 'የክፍያ ጊዜ ቀርቧል',
     'የክፍያ ማስታወሻ፦ ለ{reference} (የሂሳብ መጠየቂያ {invoiceNumber}) {amount} {currency} እስከ {dueDate} {dueTime} መከፈል አለበት። እዚህ ይክፈሉ፦ {paymentLink}',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
