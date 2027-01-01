-- Uganda's texts telling a provider that a visit was removed from their work, as for Ethiopia
-- (V20270102_0603): notification type assignment.visit-removed, arguments visitDate and visitTime.
-- Uganda's only market language is English.

INSERT INTO notification_templates (id, market_id, notification_type, channel, language_code, template_version,
                                    subject, body, needs_review, effective_from, version, created_at, updated_at)
VALUES
    ('01a2d086-584e-7e55-8072-9f5b4e3d6c05', '01a2a257-e901-71c7-8714-5553c9e209db',
     'assignment.visit-removed', 'SMS', 'en', 1, NULL,
     'The visit on {visitDate} at {visitTime} has been removed from your work. Please do not go.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z'),
    ('01a2d086-584f-7f66-9183-a06c5f4e7d06', '01a2a257-e901-71c7-8714-5553c9e209db',
     'assignment.visit-removed', 'IN_APP', 'en', 1, 'Visit removed',
     'The visit on {visitDate} at {visitTime} has been removed from your work. Please do not go.',
     false, '2026-12-01T00:00:00Z', 0, '2026-12-01T00:00:00Z', '2026-12-01T00:00:00Z');
