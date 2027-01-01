-- Uganda's first-visit review block and lapse reminder, as for Ethiopia (V20270102_0801): EVERY VALUE
-- HERE IS ILLUSTRATIVE (Design §5.2). OPEN-QUESTION (P1.S0-C, Q7): 48 hours after a review's due
-- time, an unreviewed first visit blocks the provider's visits with the household. Owner decision
-- 2027-01-01: the provider is reminded 30 days before a safeguarding check lapses by time.
-- Notification type support.safeguarding-clearance-lapsing, argument validUntil (the last valid day). Uganda's only market
-- language is English.

UPDATE safeguarding_requirement_items
SET review_overdue_block_hours = 48, version = version + 1, updated_at = '2027-01-02T06:00:00Z'
WHERE market_id = '01a2a257-e901-71c7-8714-5553c9e209db' AND kind = 'FIRST_VISIT_REVIEW';

UPDATE safeguarding_settings
SET clearance_lapse_reminder_days = 30, requirements_version = requirements_version + 1, version = version + 1,
    updated_at = '2027-01-02T06:00:00Z'
WHERE market_id = '01a2a257-e901-71c7-8714-5553c9e209db';

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2d198-6138-7be0-a9b9-d3d53e6e6210', '01a2a257-e901-71c7-8714-5553c9e209db',
     'support.safeguarding-clearance-lapsing', 'SMS', 'en', 1, NULL,
     'One of your safeguarding checks is valid until {validUntil}. Renew it before then to keep the visits that need it.',
     false, '2026-12-01T00:00:00Z', 0, '2027-01-02T06:00:00Z', '2027-01-02T06:00:00Z'),
    ('01a2d198-6138-7398-b7ea-2eff37aea605', '01a2a257-e901-71c7-8714-5553c9e209db',
     'support.safeguarding-clearance-lapsing', 'IN_APP', 'en', 1, 'A safeguarding check needs renewing soon',
     'One of your safeguarding checks is valid until {validUntil}. Renew it before then to keep the visits that need it.',
     false, '2026-12-01T00:00:00Z', 0, '2027-01-02T06:00:00Z', '2027-01-02T06:00:00Z');
