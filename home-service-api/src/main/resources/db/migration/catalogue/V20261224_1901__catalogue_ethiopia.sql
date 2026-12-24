-- Ethiopia catalogue seed (Plan P0.21): the two risk tiers of Design §3.2, and ONE ILLUSTRATIVE
-- cleaning service so that the catalogue, its form and its availability have data in every
-- environment. The category, service, variants, inclusions, exclusions and zone availability are
-- sample data (illustrative = true), not the launch catalogue, and carry NO PRICES: pricing is
-- configured separately (P0.23).
-- OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/29, "launch catalogue"):
-- operations define the launch catalogue for Ethiopia (Design §3.1 lists the categories); these
-- illustrative rows are replaced then.
--
-- The service's illustrative form is a published catalogue.form configuration version, which only
-- the administration module's API may write (status history and audit included). The catalogue
-- module's IllustrativeFormSeed publishes it at start-up from
-- catalogue/illustrative-forms/ET/house-cleaning.json, while the service has no form version yet,
-- and only where home-service.catalogue.illustrative-forms.enabled is true (local and test). Its
-- bounds (hours, bedrooms, household size) are illustrative too.
--
-- Amharic text is AI-written and marked needs_review = true until a native speaker checks it.
-- IDs are fixed UUIDv7 values so that every environment has the same rows.

INSERT INTO risk_tiers (id, market_id, code, sort_order, version, created_at, updated_at) VALUES
    ('01a2a96c-a780-7001-a6b9-6083ebf05d59', '01a2a257-e900-707e-b680-b0b449442485', 'standard', 1, 0,
     '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-7002-bcd7-f8f6ddae6aca', '01a2a257-e900-707e-b680-b0b449442485', 'enhanced-safeguarding', 2, 0,
     '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z');

INSERT INTO risk_tier_names (risk_tier_id, language_code, name, needs_review) VALUES
    ('01a2a96c-a780-7001-a6b9-6083ebf05d59', 'en', 'Standard', false),
    ('01a2a96c-a780-7001-a6b9-6083ebf05d59', 'am', 'መደበኛ', true),
    ('01a2a96c-a780-7002-bcd7-f8f6ddae6aca', 'en', 'Enhanced safeguarding', false),
    ('01a2a96c-a780-7002-bcd7-f8f6ddae6aca', 'am', 'የተጠናከረ ጥበቃ', true);

INSERT INTO service_categories (id, market_id, code, sort_order, illustrative, active, version, created_at, updated_at)
VALUES ('01a2a96c-a780-7003-8427-5be7586ae88c', '01a2a257-e900-707e-b680-b0b449442485', 'cleaning', 1, true, true, 0,
        '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z');

INSERT INTO service_category_texts (service_category_id, language_code, name, description, needs_review) VALUES
    ('01a2a96c-a780-7003-8427-5be7586ae88c', 'en', 'Cleaning', 'Illustrative: home cleaning services.', false),
    ('01a2a96c-a780-7003-8427-5be7586ae88c', 'am', 'ጽዳት', 'ለማሳያ የቀረበ፦ የቤት ጽዳት አገልግሎቶች።', true);

-- Supported models from Design §3.1 (house cleaning: visit and recurring); risk tier Standard.
INSERT INTO services (id, market_id, category_id, risk_tier_id, code, sort_order, illustrative, active, version,
                      created_at, updated_at)
VALUES ('01a2a96c-a780-7004-bed5-d4d36fe5bbea', '01a2a257-e900-707e-b680-b0b449442485',
        '01a2a96c-a780-7003-8427-5be7586ae88c', '01a2a96c-a780-7001-a6b9-6083ebf05d59', 'house-cleaning', 1, true, true,
        0, '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z');

INSERT INTO service_texts (service_id, language_code, name, description, needs_review) VALUES
    ('01a2a96c-a780-7004-bed5-d4d36fe5bbea', 'en', 'House cleaning',
     'Illustrative sample service: regular and deep cleaning of a home.', false),
    ('01a2a96c-a780-7004-bed5-d4d36fe5bbea', 'am', 'የቤት ጽዳት', 'ለማሳያ የቀረበ አገልግሎት፦ የቤት መደበኛ እና ጥልቅ ጽዳት።', true);

INSERT INTO service_models (service_id, model) VALUES
    ('01a2a96c-a780-7004-bed5-d4d36fe5bbea', 'ONE_TIME_VISIT'),
    ('01a2a96c-a780-7004-bed5-d4d36fe5bbea', 'RECURRING_PLAN');

INSERT INTO service_variants (id, market_id, service_id, code, sort_order, active, version, created_at, updated_at) VALUES
    ('01a2a96c-a780-7005-9feb-65df716a22c4', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', 'regular', 1, true, 0, '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-7006-92fc-f09cf6f4df2b', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', 'deep', 2, true, 0, '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z');

INSERT INTO service_variant_texts (service_variant_id, language_code, name, description, needs_review) VALUES
    ('01a2a96c-a780-7005-9feb-65df716a22c4', 'en', 'Regular cleaning', 'Routine cleaning of the rooms you choose.', false),
    ('01a2a96c-a780-7005-9feb-65df716a22c4', 'am', 'መደበኛ ጽዳት', 'የመረጧቸውን ክፍሎች መደበኛ ጽዳት።', true),
    ('01a2a96c-a780-7006-92fc-f09cf6f4df2b', 'en', 'Deep cleaning',
     'A thorough clean, including inside cupboards and appliances.', false),
    ('01a2a96c-a780-7006-92fc-f09cf6f4df2b', 'am', 'ጥልቅ ጽዳት', 'የቁም ሳጥኖችንና የቤት ዕቃዎችን ውስጥ ጨምሮ ጥልቅ ጽዳት።', true);

-- Illustrative scope. The exclusion of trades is Design §3.1; the rest is sample text.
INSERT INTO service_scope_items (id, market_id, service_id, variant_id, kind, code, sort_order, version, created_at,
                                 updated_at) VALUES
    ('01a2a96c-a780-7007-8338-6aaa8c0bdb95', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', NULL, 'INCLUDED', 'dusting', 1, 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-7008-bb40-a5f85a6003c2', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', NULL, 'INCLUDED', 'floors', 2, 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-7009-bde4-b8b2ec81aff2', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', NULL, 'INCLUDED', 'kitchen-and-bathrooms', 3, 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-700a-a86b-baa46be492ed', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', '01a2a96c-a780-7006-92fc-f09cf6f4df2b', 'INCLUDED', 'inside-cupboards', 1,
     0, '2026-12-24T19:00:00Z', '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-700b-a862-c7338281c9f1', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', NULL, 'EXCLUDED', 'trades', 1, 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-700c-a1df-6069cd08ec69', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', NULL, 'EXCLUDED', 'laundry-and-ironing', 2, 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z');

INSERT INTO service_scope_item_names (service_scope_item_id, language_code, name, needs_review) VALUES
    ('01a2a96c-a780-7007-8338-6aaa8c0bdb95', 'en', 'Dusting and wiping of surfaces', false),
    ('01a2a96c-a780-7007-8338-6aaa8c0bdb95', 'am', 'አቧራ ማራገፍና ገጽታዎችን መወልወል', true),
    ('01a2a96c-a780-7008-bb40-a5f85a6003c2', 'en', 'Sweeping and mopping floors', false),
    ('01a2a96c-a780-7008-bb40-a5f85a6003c2', 'am', 'ወለል መጥረግና መወልወል', true),
    ('01a2a96c-a780-7009-bde4-b8b2ec81aff2', 'en', 'Cleaning the kitchen and bathrooms', false),
    ('01a2a96c-a780-7009-bde4-b8b2ec81aff2', 'am', 'ኩሽናና መታጠቢያ ቤቶችን ማጽዳት', true),
    ('01a2a96c-a780-700a-a86b-baa46be492ed', 'en', 'Inside cupboards and appliances', false),
    ('01a2a96c-a780-700a-a86b-baa46be492ed', 'am', 'የቁም ሳጥኖችና የቤት ዕቃዎች ውስጥ', true),
    ('01a2a96c-a780-700b-a862-c7338281c9f1', 'en', 'Plumbing, electrical work and other trades', false),
    ('01a2a96c-a780-700b-a862-c7338281c9f1', 'am', 'የቧንቧ፣ የኤሌክትሪክና ሌሎች የሙያ ሥራዎች', true),
    ('01a2a96c-a780-700c-a1df-6069cd08ec69', 'en', 'Laundry and ironing, unless chosen as extras', false),
    ('01a2a96c-a780-700c-a1df-6069cd08ec69', 'am', 'ልብስ ማጠብና መተኮስ፣ እንደ ተጨማሪ ካልተመረጡ በስተቀር', true);

-- Available in the three illustrative Addis Ababa zones of V20261224_1201.
INSERT INTO service_zones (id, market_id, service_id, coverage_zone_id, version, created_at, updated_at) VALUES
    ('01a2a96c-a780-700d-9493-6aa424a568d1', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', '01a2a7ec-220b-7d81-a9ce-c1ff83b759d3', 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-700e-a3ad-7be689bd03ae', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', '01a2a7ec-220c-7a75-bcd7-7d9e226d490a', 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z'),
    ('01a2a96c-a780-700f-bff9-17c2aafe6e80', '01a2a257-e900-707e-b680-b0b449442485',
     '01a2a96c-a780-7004-bed5-d4d36fe5bbea', '01a2a7ec-220d-77d9-9393-e887e1a9e7ac', 0, '2026-12-24T19:00:00Z',
     '2026-12-24T19:00:00Z');
