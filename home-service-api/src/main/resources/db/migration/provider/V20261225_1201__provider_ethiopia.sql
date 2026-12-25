-- Ethiopia's provider configuration (Plan P1.B1; provider.yaml ProviderRequirements). EVERY VALUE
-- HERE IS ILLUSTRATIVE (Design §5.2), a placeholder until the owner confirms it, and the rows say
-- so (illustrative = true):
-- OPEN-QUESTION (P1.B0-C, Q4; https://github.com/zekariass/home-service/pull/44): which checks are
-- mandatory for each risk tier. Placeholder from Design §3.2: standard requires the interview and
-- skills assessment, identity and document verification, reference checks and training;
-- enhanced-safeguarding also requires the police clearance and the health check (on the whole
-- tier, elderly care included, until configured per service) and needs vetting approval.
-- OPEN-QUESTION (P1.B0-C, Q6): the expiry warning window, 30 days from Plan P1.B1 and Design §8.3,
-- where it is a configurable example.
-- OPEN-QUESTION (P1.B0-C, Q7, Q8): the skill vocabulary and certification levels. Placeholder: one
-- skill, `cleaner` (the code the pay book's skill conditions match), for the illustrative cleaning
-- category, with levels level-1 to level-3 (Design §7.4 "for example Level 1, 2 and 3").
-- Amharic names are AI-written and marked needs_review = true until a native speaker checks them.
-- IDs are fixed UUIDv7 values so that every environment has the same rows.

INSERT INTO provider_settings (id, market_id, document_expiry_warning_days, document_expiry_warning_days_illustrative,
                               version, created_at, updated_at)
VALUES ('01a2ad12-7e00-7001-9a00-6c2f7d3e1a01', '01a2a257-e900-707e-b680-b0b449442485', 30, true, 0,
        '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z');

INSERT INTO provider_requirement_sets (id, market_id, risk_tier_code, required_stages, vetting_approval_required,
                                       illustrative, version, created_at, updated_at) VALUES
    ('01a2ad12-7e00-7002-8b11-3d4e5f607182', '01a2a257-e900-707e-b680-b0b449442485', 'standard',
     ARRAY['INTERVIEW_AND_SKILLS_ASSESSMENT', 'IDENTITY_AND_DOCUMENT_VERIFICATION', 'REFERENCE_CHECKS', 'TRAINING'],
     false, true, 0, '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z'),
    ('01a2ad12-7e00-7003-9c22-4e5f60718293', '01a2a257-e900-707e-b680-b0b449442485', 'enhanced-safeguarding',
     ARRAY['INTERVIEW_AND_SKILLS_ASSESSMENT', 'IDENTITY_AND_DOCUMENT_VERIFICATION', 'REFERENCE_CHECKS',
           'POLICE_CLEARANCE', 'HEALTH_CHECK', 'TRAINING'],
     true, true, 0, '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z');

INSERT INTO provider_skill_definitions (id, market_id, code, category_code, sort_order, illustrative, version,
                                        created_at, updated_at)
VALUES ('01a2ad12-7e00-7004-8d33-5f60718293a4', '01a2a257-e900-707e-b680-b0b449442485', 'cleaner', 'cleaning', 1, true,
        0, '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z');

INSERT INTO provider_skill_definition_names (skill_definition_id, language_code, name, needs_review) VALUES
    ('01a2ad12-7e00-7004-8d33-5f60718293a4', 'en', 'Cleaner', false),
    ('01a2ad12-7e00-7004-8d33-5f60718293a4', 'am', 'የቤት ጽዳት ባለሙያ', true);

INSERT INTO provider_certification_levels (id, market_id, skill_definition_id, code, sort_order, version, created_at,
                                           updated_at) VALUES
    ('01a2ad12-7e00-7005-9e44-60718293a4b5', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2ad12-7e00-7004-8d33-5f60718293a4', 'level-1', 1, 0, '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z'),
    ('01a2ad12-7e00-7006-8f55-718293a4b5c6', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2ad12-7e00-7004-8d33-5f60718293a4', 'level-2', 2, 0, '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z'),
    ('01a2ad12-7e00-7007-a066-8293a4b5c6d7', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2ad12-7e00-7004-8d33-5f60718293a4', 'level-3', 3, 0, '2026-12-25T12:00:00Z', '2026-12-25T12:00:00Z');

INSERT INTO provider_certification_level_names (certification_level_id, language_code, name, needs_review) VALUES
    ('01a2ad12-7e00-7005-9e44-60718293a4b5', 'en', 'Level 1', false),
    ('01a2ad12-7e00-7005-9e44-60718293a4b5', 'am', 'ደረጃ 1', true),
    ('01a2ad12-7e00-7006-8f55-718293a4b5c6', 'en', 'Level 2', false),
    ('01a2ad12-7e00-7006-8f55-718293a4b5c6', 'am', 'ደረጃ 2', true),
    ('01a2ad12-7e00-7007-a066-8293a4b5c6d7', 'en', 'Level 3', false),
    ('01a2ad12-7e00-7007-a066-8293a4b5c6d7', 'am', 'ደረጃ 3', true);
