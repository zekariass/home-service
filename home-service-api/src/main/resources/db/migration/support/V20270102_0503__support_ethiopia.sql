-- Ethiopia's safeguarding configuration (Plan P1.S1; support.yaml, SAFEGUARDING REQUIREMENTS and
-- CONFIGURATION). EVERY VALUE HERE IS ILLUSTRATIVE (Design §5.2), a placeholder until the owner and
-- counsel confirm it for the market, and the rows say so (illustrative = true). The owner accepted
-- the register's recommendations on 2026-12-31 (docs/DECISION_REGISTER.md, S0-C):
-- OPEN-QUESTION (P1.S0-C, Q2; https://github.com/zekariass/home-service/pull/95): which checks are
-- required. Placeholder, accepted "if counsel confirms that police clearance and health checks can
-- be required" (Design §19 item 8): the enhanced-safeguarding tier requires the police clearance
-- and the health check (the provider module's stages), the safeguarding training module, an
-- approved meet-and-greet with the household, and first-visit reviews (P1.S1-2); the standard tier
-- requires nothing here (an empty set); no service has an override.
-- OPEN-QUESTION (P1.S0-C, Q3): renewals. Register recommendation: the police clearance and the health
-- check every 12 months (reverify_after_months = 12); the training refresher is P1.T1-decisions
-- (none here); a meet-and-greet does not expire.
-- OPEN-QUESTION (P1.S0-C, Q4): the safeguarding training module's code, `safeguarding-basics`.
-- Nobody meets it until training publishes that module and the provider completes it.
-- OPEN-QUESTION (P1.S0-C, Q6): the first meet-and-greet of a provider with a household for a
-- placement in these categories is held in person (register: "the first meet-and-greet for a
-- childcare placement should be in person"); `childcare` is the category code the launch catalogue
-- is expected to use, not yet seeded.
-- OPEN-QUESTION (P1.S0-C, Q7): 3 first visits reviewed, each due 24 hours after the visit (P1.S1-2).
-- OPEN-QUESTION (P1.S0-C, Q10): access-log retention absent: entries are kept.
-- IDs are fixed UUIDv7 values so that every environment has the same rows.

INSERT INTO safeguarding_settings (id, market_id, requirements_version, access_log_retention_months,
                                   access_log_retention_illustrative, in_person_first_placement_category_codes,
                                   illustrative, version, created_at, updated_at)
VALUES ('01a2d48d-ea00-7001-8000-cb9c295b5903', '01a2a257-e900-707e-b680-b0b449442485', 1, NULL, true, ARRAY['childcare'], true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z');

INSERT INTO safeguarding_requirement_sets (id, market_id, risk_tier_code, service_code, illustrative, version,
                                           created_at, updated_at) VALUES
    ('01a2d48d-ea00-7002-8001-a4fd7cbdd1d7', '01a2a257-e900-707e-b680-b0b449442485', 'standard', NULL, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z'),
    ('01a2d48d-ea00-7003-8002-0f40f56eda85', '01a2a257-e900-707e-b680-b0b449442485', 'enhanced-safeguarding', NULL, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z');

INSERT INTO safeguarding_requirement_items (id, market_id, set_id, code, kind, provider_stage, training_module_code,
                                            reverify_after_months, reviewed_visit_count, review_due_hours_after_visit,
                                            sort_order, illustrative, version, created_at, updated_at) VALUES
    ('01a2d48d-ea00-7004-8003-aae4110845b9', '01a2a257-e900-707e-b680-b0b449442485', '01a2d48d-ea00-7003-8002-0f40f56eda85', 'police-clearance', 'PROVIDER_CHECK',
     'POLICE_CLEARANCE', NULL, 12, NULL, NULL, 1, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z'),
    ('01a2d48d-ea00-7005-8004-b9dbc39db75d', '01a2a257-e900-707e-b680-b0b449442485', '01a2d48d-ea00-7003-8002-0f40f56eda85', 'health-check', 'PROVIDER_CHECK',
     'HEALTH_CHECK', NULL, 12, NULL, NULL, 2, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z'),
    ('01a2d48d-ea00-7006-8005-2758701ba4f3', '01a2a257-e900-707e-b680-b0b449442485', '01a2d48d-ea00-7003-8002-0f40f56eda85', 'safeguarding-training', 'TRAINING_MODULE',
     NULL, 'safeguarding-basics', NULL, NULL, NULL, 3, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z'),
    ('01a2d48d-ea00-7007-8006-729c4abcfa3c', '01a2a257-e900-707e-b680-b0b449442485', '01a2d48d-ea00-7003-8002-0f40f56eda85', 'meet-and-greet', 'MEET_AND_GREET',
     NULL, NULL, NULL, NULL, NULL, 4, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z'),
    ('01a2d48d-ea00-7008-8007-26b211b743f4', '01a2a257-e900-707e-b680-b0b449442485', '01a2d48d-ea00-7003-8002-0f40f56eda85', 'first-visit-review', 'FIRST_VISIT_REVIEW',
     NULL, NULL, NULL, 3, 24, 5, true, 0, '2027-01-02T04:00:00Z', '2027-01-02T04:00:00Z');
