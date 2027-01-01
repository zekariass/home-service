-- Ethiopia's first-visit review block and lapse reminder (Plan P1.S1, slice 2; support.yaml,
-- FIRST-VISIT REVIEWS and RE-VERIFICATION LAPSES). EVERY VALUE HERE IS ILLUSTRATIVE (Design §5.2).
-- OPEN-QUESTION (P1.S0-C, Q7; https://github.com/zekariass/home-service/pull/95): the owner accepted
-- the register's recommendation on 2026-12-31, "accept 3 and 24 hours, but block the next visit when
-- a review is more than 48 hours overdue": 48 hours after a review's due time, an unreviewed first
-- visit blocks the provider's visits with the household.
-- Owner decision 2027-01-01: a safeguarding check that lapses by time is treated like a revocation,
-- and the provider is reminded 30 days before (ILLUSTRATIVE, per market).
-- The reminder's texts: notification type support.safeguarding-clearance-lapsing, to the provider,
-- with the argument validUntil (the last market-local day the check is valid; it lapses the day after). The Amharic text is
-- AI-written and marked needs_review = true until a native speaker checks it.

UPDATE safeguarding_requirement_items
SET review_overdue_block_hours = 48, version = version + 1, updated_at = '2027-01-02T06:00:00Z'
WHERE market_id = '01a2a257-e900-707e-b680-b0b449442485' AND kind = 'FIRST_VISIT_REVIEW';

UPDATE safeguarding_settings
SET clearance_lapse_reminder_days = 30, requirements_version = requirements_version + 1, version = version + 1,
    updated_at = '2027-01-02T06:00:00Z'
WHERE market_id = '01a2a257-e900-707e-b680-b0b449442485';

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2d198-6138-7e99-8751-dee2d170533e', '01a2a257-e900-707e-b680-b0b449442485',
     'support.safeguarding-clearance-lapsing', 'SMS', 'en', 1, NULL,
     'One of your safeguarding checks is valid until {validUntil}. Renew it before then to keep the visits that need it.',
     false, '2026-12-01T00:00:00Z', 0, '2027-01-02T06:00:00Z', '2027-01-02T06:00:00Z'),
    ('01a2d198-6138-736a-9b96-5d60426dcdb4', '01a2a257-e900-707e-b680-b0b449442485',
     'support.safeguarding-clearance-lapsing', 'SMS', 'am', 1, NULL,
     'ከደህንነት ማረጋገጫዎችዎ አንዱ እስከ {validUntil} ድረስ ብቻ ያገለግላል። የሚያስፈልጋቸውን ጉብኝቶች ለመቀጠል ከዚያ በፊት ያድሱት።',
     true, '2026-12-01T00:00:00Z', 0, '2027-01-02T06:00:00Z', '2027-01-02T06:00:00Z'),
    ('01a2d198-6138-7114-a98c-10112004ec8e', '01a2a257-e900-707e-b680-b0b449442485',
     'support.safeguarding-clearance-lapsing', 'IN_APP', 'en', 1, 'A safeguarding check needs renewing soon',
     'One of your safeguarding checks is valid until {validUntil}. Renew it before then to keep the visits that need it.',
     false, '2026-12-01T00:00:00Z', 0, '2027-01-02T06:00:00Z', '2027-01-02T06:00:00Z'),
    ('01a2d198-6138-78dd-b310-c103dfa5cc65', '01a2a257-e900-707e-b680-b0b449442485',
     'support.safeguarding-clearance-lapsing', 'IN_APP', 'am', 1, 'የደህንነት ማረጋገጫዎ በቅርቡ መታደስ አለበት',
     'ከደህንነት ማረጋገጫዎችዎ አንዱ እስከ {validUntil} ድረስ ብቻ ያገለግላል። የሚያስፈልጋቸውን ጉብኝቶች ለመቀጠል ከዚያ በፊት ያድሱት።',
     true, '2026-12-01T00:00:00Z', 0, '2027-01-02T06:00:00Z', '2027-01-02T06:00:00Z');
