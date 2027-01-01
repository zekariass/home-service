-- Ethiopia's texts telling a provider that a visit was removed from their work (Plan P1.R1, Design
-- §6.3: "The provider is told"; decided by the owner, 2027-01-01, PR #128): the assignment module
-- sends the notification type assignment.visit-removed to the provider whose offered or accepted
-- assignment ended because the visit was skipped, rescheduled or cancelled, with the arguments
-- visitDate and visitTime (local to the service location). The Amharic text is AI-written and
-- marked needs_review = true until a native speaker checks it.

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2d086-584a-7a11-8c3e-5b1f0a9d2e01', '01a2a257-e900-707e-b680-b0b449442485',
     'assignment.visit-removed', 'SMS', 'en', 1, NULL,
     'The visit on {visitDate} at {visitTime} has been removed from your work. Please do not go.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-584b-7b22-9d4f-6c2e1b0a3f02', '01a2a257-e900-707e-b680-b0b449442485',
     'assignment.visit-removed', 'SMS', 'am', 1, NULL,
     'በ{visitDate} {visitTime} የነበረው ጉብኝት ከስራዎ ተወግዷል። እባክዎ አይሂዱ።',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-584c-7c33-ae50-7d3f2c1b4a03', '01a2a257-e900-707e-b680-b0b449442485',
     'assignment.visit-removed', 'IN_APP', 'en', 1, 'Visit removed',
     'The visit on {visitDate} at {visitTime} has been removed from your work. Please do not go.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-584d-7d44-bf61-8e4a3d2c5b04', '01a2a257-e900-707e-b680-b0b449442485',
     'assignment.visit-removed', 'IN_APP', 'am', 1, 'ጉብኝቱ ተወግዷል',
     'በ{visitDate} {visitTime} የነበረው ጉብኝት ከስራዎ ተወግዷል። እባክዎ አይሂዱ።',
     true, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
