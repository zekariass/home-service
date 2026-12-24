-- ILLUSTRATIVE sample template for Ethiopia (Design §11, AGENTS.md section 7): it shows the shape
-- of a template (ICU MessageFormat placeholders, one row per channel and language) and is sent by no
-- business flow. Real notification types and their texts are added by the modules that send them,
-- and reviewed with the owner.
--
-- The Amharic text is AI-written and marked needs_review = true until a native speaker checks it.
-- visitDate and visitTime are rendered by the communications module through shared.calendar: the
-- Ethiopian date with the Gregorian date alongside, and the time in both conventions (Design §13.2).

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2a8fe-ca80-7027-9c29-55f3ffbd38b4', '01a2a257-e900-707e-b680-b0b449442485', 'sample.illustrative-notice',
     'SMS', 'en', 1, NULL,
     'Illustrative sample: your visit is on {visitDate} at {visitTime}.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2a8fe-ca80-7be3-a26d-6bfe2dea765f', '01a2a257-e900-707e-b680-b0b449442485', 'sample.illustrative-notice',
     'SMS', 'am', 1, NULL,
     'የናሙና መልዕክት፦ ጉብኝትዎ {visitDate} {visitTime} ላይ ነው።',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2a8fe-ca80-7bb1-ab71-bc9024fef32a', '01a2a257-e900-707e-b680-b0b449442485', 'sample.illustrative-notice',
     'IN_APP', 'en', 1, 'Illustrative sample',
     'Illustrative sample: your visit is on {visitDate} at {visitTime}.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2a8fe-ca80-7933-ba8c-eacc8b9491bf', '01a2a257-e900-707e-b680-b0b449442485', 'sample.illustrative-notice',
     'IN_APP', 'am', 1, 'የናሙና መልዕክት',
     'የናሙና መልዕክት፦ ጉብኝትዎ {visitDate} {visitTime} ላይ ነው።',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
