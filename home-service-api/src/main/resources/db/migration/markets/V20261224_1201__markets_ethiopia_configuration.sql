-- Ethiopia launch configuration (Plan P0.13; Design §13.2): city names, the sub-cities of
-- Addis Ababa, illustrative coverage zones, the address schema, ID types, public holidays and
-- illustrative business hours. Plus the English name of Kampala, Uganda's seeded city.
--
-- IDs are fixed UUIDv7 values so that every environment has the same rows (as in P0.05).
-- Amharic text is AI-written and marked needs_review = true until a native speaker checks it.
-- Rows marked illustrative are placeholders, not operating decisions (AGENTS.md rule 3).

-- City names ---------------------------------------------------------------------------------

INSERT INTO city_names (city_id, language_code, name, needs_review) VALUES
    ('01a2a257-e902-720c-ae6b-21560f08ddbf', 'en', 'Addis Ababa', false),
    ('01a2a257-e902-720c-ae6b-21560f08ddbf', 'am', 'አዲስ አበባ', true),
    ('01a2a257-e903-72f8-b839-5895b816ef90', 'en', 'Kampala', false);

-- Sub-cities of Addis Ababa: the eleven sub-cities, including Lemi Kura (created in 2020). ----

INSERT INTO sub_cities (id, market_id, city_id, name, active, version, created_at, updated_at) VALUES
    ('01a2a7ec-2200-70a8-bdd4-6dcf82d62d5b', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Addis Ketema', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2201-7922-908a-04fe51ef62a7', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Akaky Kaliti', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2202-7fbe-a8f2-706e35cbb699', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Arada', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2203-7072-8f15-adc36221eb3e', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Bole', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2204-7d47-8568-1acdf724b1a5', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Gullele', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2205-7601-a4b6-0597e7a8c41a', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Kirkos', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2206-7641-9c4f-8991f6e58b8e', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Kolfe Keranio', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2207-73f4-b295-a0a620c6be98', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Lemi Kura', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2208-7748-977c-c2cfbd8d6052', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Lideta', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2209-7eae-b04d-810ac79b3adf', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Nifas Silk-Lafto', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-220a-75b5-98f5-ced677e9078f', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf', 'Yeka', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z');

INSERT INTO sub_city_names (sub_city_id, language_code, name, needs_review) VALUES
    ('01a2a7ec-2200-70a8-bdd4-6dcf82d62d5b', 'en', 'Addis Ketema', false),
    ('01a2a7ec-2200-70a8-bdd4-6dcf82d62d5b', 'am', 'አዲስ ከተማ', true),
    ('01a2a7ec-2201-7922-908a-04fe51ef62a7', 'en', 'Akaky Kaliti', false),
    ('01a2a7ec-2201-7922-908a-04fe51ef62a7', 'am', 'አቃቂ ቃሊቲ', true),
    ('01a2a7ec-2202-7fbe-a8f2-706e35cbb699', 'en', 'Arada', false),
    ('01a2a7ec-2202-7fbe-a8f2-706e35cbb699', 'am', 'አራዳ', true),
    ('01a2a7ec-2203-7072-8f15-adc36221eb3e', 'en', 'Bole', false),
    ('01a2a7ec-2203-7072-8f15-adc36221eb3e', 'am', 'ቦሌ', true),
    ('01a2a7ec-2204-7d47-8568-1acdf724b1a5', 'en', 'Gullele', false),
    ('01a2a7ec-2204-7d47-8568-1acdf724b1a5', 'am', 'ጉለሌ', true),
    ('01a2a7ec-2205-7601-a4b6-0597e7a8c41a', 'en', 'Kirkos', false),
    ('01a2a7ec-2205-7601-a4b6-0597e7a8c41a', 'am', 'ቂርቆስ', true),
    ('01a2a7ec-2206-7641-9c4f-8991f6e58b8e', 'en', 'Kolfe Keranio', false),
    ('01a2a7ec-2206-7641-9c4f-8991f6e58b8e', 'am', 'ኮልፌ ቀራኒዮ', true),
    ('01a2a7ec-2207-73f4-b295-a0a620c6be98', 'en', 'Lemi Kura', false),
    ('01a2a7ec-2207-73f4-b295-a0a620c6be98', 'am', 'ለሚ ኩራ', true),
    ('01a2a7ec-2208-7748-977c-c2cfbd8d6052', 'en', 'Lideta', false),
    ('01a2a7ec-2208-7748-977c-c2cfbd8d6052', 'am', 'ልደታ', true),
    ('01a2a7ec-2209-7eae-b04d-810ac79b3adf', 'en', 'Nifas Silk-Lafto', false),
    ('01a2a7ec-2209-7eae-b04d-810ac79b3adf', 'am', 'ንፋስ ስልክ ላፍቶ', true),
    ('01a2a7ec-220a-75b5-98f5-ced677e9078f', 'en', 'Yeka', false),
    ('01a2a7ec-220a-75b5-98f5-ced677e9078f', 'am', 'የካ', true);

-- Coverage zones: ILLUSTRATIVE ONLY. Three simple, non-overlapping rectangles roughly around
-- parts of Bole, Kirkos and Arada, so that the point-in-zone lookup has data in every
-- environment. They are not real service areas and do not follow sub-city boundaries.
-- OPEN-QUESTION (P0.13 PR, "coverage zones"): operations draws the launch zones (Market Pack
-- item 5); these rows are replaced then.
-- WKT coordinates are longitude latitude.

INSERT INTO coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version, created_at, updated_at) VALUES
    ('01a2a7ec-220b-7d81-a9ce-c1ff83b759d3', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf',
     'Bole (illustrative)',
     ST_GeogFromText('SRID=4326;MULTIPOLYGON(((38.770 8.975, 38.830 8.975, 38.830 9.015, 38.770 9.015, 38.770 8.975)))'),
     true, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-220c-7a75-bcd7-7d9e226d490a', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf',
     'Kirkos (illustrative)',
     ST_GeogFromText('SRID=4326;MULTIPOLYGON(((38.735 8.995, 38.760 8.995, 38.760 9.020, 38.735 9.020, 38.735 8.995)))'),
     true, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-220d-77d9-9393-e887e1a9e7ac', '01a2a257-e900-707e-b680-b0b449442485', '01a2a257-e902-720c-ae6b-21560f08ddbf',
     'Arada (illustrative)',
     ST_GeogFromText('SRID=4326;MULTIPOLYGON(((38.735 9.025, 38.765 9.025, 38.765 9.050, 38.735 9.050, 38.735 9.025)))'),
     true, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z');

INSERT INTO coverage_zone_names (coverage_zone_id, language_code, name, needs_review) VALUES
    ('01a2a7ec-220b-7d81-a9ce-c1ff83b759d3', 'en', 'Bole (illustrative)', false),
    ('01a2a7ec-220b-7d81-a9ce-c1ff83b759d3', 'am', 'ቦሌ (ለማሳያ)', true),
    ('01a2a7ec-220c-7a75-bcd7-7d9e226d490a', 'en', 'Kirkos (illustrative)', false),
    ('01a2a7ec-220c-7a75-bcd7-7d9e226d490a', 'am', 'ቂርቆስ (ለማሳያ)', true),
    ('01a2a7ec-220d-77d9-9393-e887e1a9e7ac', 'en', 'Arada (illustrative)', false),
    ('01a2a7ec-220d-77d9-9393-e887e1a9e7ac', 'am', 'አራዳ (ለማሳያ)', true);

-- Address schema (Design §13.2): map pin first, then city, sub-city and woreda, an optional house
-- number, a landmark description, and building, floor and apartment. No postcode, ever.
-- OPEN-QUESTION (P0.13 PR, "address fields"): required flags follow a plain reading of §13.2
-- (only the house number is called optional there; building, floor and apartment do not apply
-- to every home). 200 characters is a technical cap, not a product rule.

INSERT INTO address_fields (id, market_id, field_key, input_type, sort_order, required, max_length, version, created_at, updated_at) VALUES
    ('01a2a7ec-220e-72c5-b109-f067ba2abf09', '01a2a257-e900-707e-b680-b0b449442485', 'location', 'LOCATION', 1, true, NULL, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-220f-7c3a-877f-bef1eb4e3aa9', '01a2a257-e900-707e-b680-b0b449442485', 'city', 'CITY', 2, true, NULL, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2210-794d-98bb-28aa7a353f1d', '01a2a257-e900-707e-b680-b0b449442485', 'sub_city', 'SUB_CITY', 3, true, NULL, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2211-7de7-a33b-d07ceadbbe0d', '01a2a257-e900-707e-b680-b0b449442485', 'woreda', 'TEXT', 4, true, 200, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2212-71cc-ae6d-18c0701af9da', '01a2a257-e900-707e-b680-b0b449442485', 'house_number', 'TEXT', 5, false, 200, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2213-73dd-be96-22005d998f83', '01a2a257-e900-707e-b680-b0b449442485', 'landmark', 'TEXT', 6, true, 200, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2214-7b63-bff7-701b7cd7c164', '01a2a257-e900-707e-b680-b0b449442485', 'building', 'TEXT', 7, false, 200, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2215-737b-9164-e1bd8d9ecf20', '01a2a257-e900-707e-b680-b0b449442485', 'floor', 'TEXT', 8, false, 200, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2216-760a-9919-bc2e23719fae', '01a2a257-e900-707e-b680-b0b449442485', 'apartment', 'TEXT', 9, false, 200, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z');

INSERT INTO address_field_labels (address_field_id, language_code, name, needs_review) VALUES
    ('01a2a7ec-220e-72c5-b109-f067ba2abf09', 'en', 'Map pin', false),
    ('01a2a7ec-220e-72c5-b109-f067ba2abf09', 'am', 'የካርታ ምልክት', true),
    ('01a2a7ec-220f-7c3a-877f-bef1eb4e3aa9', 'en', 'City', false),
    ('01a2a7ec-220f-7c3a-877f-bef1eb4e3aa9', 'am', 'ከተማ', true),
    ('01a2a7ec-2210-794d-98bb-28aa7a353f1d', 'en', 'Sub-city', false),
    ('01a2a7ec-2210-794d-98bb-28aa7a353f1d', 'am', 'ክፍለ ከተማ', true),
    ('01a2a7ec-2211-7de7-a33b-d07ceadbbe0d', 'en', 'Woreda', false),
    ('01a2a7ec-2211-7de7-a33b-d07ceadbbe0d', 'am', 'ወረዳ', true),
    ('01a2a7ec-2212-71cc-ae6d-18c0701af9da', 'en', 'House number', false),
    ('01a2a7ec-2212-71cc-ae6d-18c0701af9da', 'am', 'የቤት ቁጥር', true),
    ('01a2a7ec-2213-73dd-be96-22005d998f83', 'en', 'Landmark', false),
    ('01a2a7ec-2213-73dd-be96-22005d998f83', 'am', 'መለያ ምልክት', true),
    ('01a2a7ec-2214-7b63-bff7-701b7cd7c164', 'en', 'Building', false),
    ('01a2a7ec-2214-7b63-bff7-701b7cd7c164', 'am', 'ሕንፃ', true),
    ('01a2a7ec-2215-737b-9164-e1bd8d9ecf20', 'en', 'Floor', false),
    ('01a2a7ec-2215-737b-9164-e1bd8d9ecf20', 'am', 'ፎቅ', true),
    ('01a2a7ec-2216-760a-9919-bc2e23719fae', 'en', 'Apartment', false),
    ('01a2a7ec-2216-760a-9919-bc2e23719fae', 'am', 'አፓርትመንት', true);

-- ID types (Design §13.2): Fayda national ID, kebele ID, passport, driving licence. ------------

INSERT INTO id_types (id, market_id, code, sort_order, active, version, created_at, updated_at) VALUES
    ('01a2a7ec-2217-7b66-a496-a2bb8d7856b7', '01a2a257-e900-707e-b680-b0b449442485', 'FAYDA', 1, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2218-7775-bf02-bf27fb712b8c', '01a2a257-e900-707e-b680-b0b449442485', 'KEBELE_ID', 2, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2219-7f7a-8fe7-31c8c8d1d72f', '01a2a257-e900-707e-b680-b0b449442485', 'PASSPORT', 3, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-221a-79fc-a320-a4865faea137', '01a2a257-e900-707e-b680-b0b449442485', 'DRIVING_LICENCE', 4, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z');

INSERT INTO id_type_names (id_type_id, language_code, name, needs_review) VALUES
    ('01a2a7ec-2217-7b66-a496-a2bb8d7856b7', 'en', 'Fayda national ID', false),
    ('01a2a7ec-2217-7b66-a496-a2bb8d7856b7', 'am', 'ፋይዳ ብሔራዊ መታወቂያ', true),
    ('01a2a7ec-2218-7775-bf02-bf27fb712b8c', 'en', 'Kebele ID', false),
    ('01a2a7ec-2218-7775-bf02-bf27fb712b8c', 'am', 'የቀበሌ መታወቂያ', true),
    ('01a2a7ec-2219-7f7a-8fe7-31c8c8d1d72f', 'en', 'Passport', false),
    ('01a2a7ec-2219-7f7a-8fe7-31c8c8d1d72f', 'am', 'ፓስፖርት', true),
    ('01a2a7ec-221a-79fc-a320-a4865faea137', 'en', 'Driving licence', false),
    ('01a2a7ec-221a-79fc-a320-a4865faea137', 'am', 'መንጃ ፈቃድ', true);

-- Public holidays (Design §13.2). Only dates that never move are given a rule:
--   Enkutatash        Meskerem 1   (11 September, or 12 September before a Gregorian leap year)
--   Meskel            Meskerem 17  (27 or 28 September)
--   Adwa Victory Day  Yekatit 23   (2 March)
--   Labour Day        1 May (Gregorian)
--   Patriots' Victory Day  Miyazia 27  (5 May)
--   Downfall of the Derg   Ginbot 20   (28 May)
-- Every other holiday is ANNOUNCED and gets no date here: Fasika and Siklet follow the Orthodox
-- Easter computus, Eid al-Fitr, Eid al-Adha and Mawlid follow the moon sighting announced each
-- year, and Genna and Timket are observed on dates that do not always follow one calendar rule.
-- OPEN-QUESTION (P0.13 PR, "public holidays"): administrators enter each year's ANNOUNCED dates
-- (none are seeded, so until then those days count as business days); the owner confirms the
-- list against the current public holiday proclamation.

INSERT INTO public_holidays (id, market_id, code, date_rule, rule_month, rule_day, active, version, created_at, updated_at) VALUES
    ('01a2a7ec-221b-76d4-b44e-88eac2dd8a1d', '01a2a257-e900-707e-b680-b0b449442485', 'ENKUTATASH', 'ETHIOPIAN_FIXED', 1, 1, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-221c-73cf-812c-526da1b34d1a', '01a2a257-e900-707e-b680-b0b449442485', 'MESKEL', 'ETHIOPIAN_FIXED', 1, 17, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-221d-7030-aec7-196d666f3ede', '01a2a257-e900-707e-b680-b0b449442485', 'GENNA', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-221e-7074-960b-18043ac2e38b', '01a2a257-e900-707e-b680-b0b449442485', 'TIMKET', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-221f-71d1-ae9a-f30aa93667fa', '01a2a257-e900-707e-b680-b0b449442485', 'ADWA_VICTORY_DAY', 'ETHIOPIAN_FIXED', 6, 23, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2220-72db-ad96-a3356554c12e', '01a2a257-e900-707e-b680-b0b449442485', 'SIKLET', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2221-782e-ac81-ddc638f95f12', '01a2a257-e900-707e-b680-b0b449442485', 'FASIKA', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2222-7d01-8dc9-68ed12c31664', '01a2a257-e900-707e-b680-b0b449442485', 'LABOUR_DAY', 'GREGORIAN_FIXED', 5, 1, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2223-76d9-ae24-1de49d07aeb2', '01a2a257-e900-707e-b680-b0b449442485', 'PATRIOTS_VICTORY_DAY', 'ETHIOPIAN_FIXED', 8, 27, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2224-77fc-832a-34fa9e2d707f', '01a2a257-e900-707e-b680-b0b449442485', 'DERG_DOWNFALL_DAY', 'ETHIOPIAN_FIXED', 9, 20, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2225-7193-b3b0-55a18a47cf12', '01a2a257-e900-707e-b680-b0b449442485', 'EID_AL_FITR', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2226-73b1-b8cc-8f583ac7e52f', '01a2a257-e900-707e-b680-b0b449442485', 'EID_AL_ADHA', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2227-7619-99da-3635623512e3', '01a2a257-e900-707e-b680-b0b449442485', 'MAWLID', 'ANNOUNCED', NULL, NULL, true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z');

INSERT INTO public_holiday_names (public_holiday_id, language_code, name, needs_review) VALUES
    ('01a2a7ec-221b-76d4-b44e-88eac2dd8a1d', 'en', 'Enkutatash (Ethiopian New Year)', false),
    ('01a2a7ec-221b-76d4-b44e-88eac2dd8a1d', 'am', 'እንቁጣጣሽ', true),
    ('01a2a7ec-221c-73cf-812c-526da1b34d1a', 'en', 'Meskel', false),
    ('01a2a7ec-221c-73cf-812c-526da1b34d1a', 'am', 'መስቀል', true),
    ('01a2a7ec-221d-7030-aec7-196d666f3ede', 'en', 'Genna (Ethiopian Christmas)', false),
    ('01a2a7ec-221d-7030-aec7-196d666f3ede', 'am', 'ገና', true),
    ('01a2a7ec-221e-7074-960b-18043ac2e38b', 'en', 'Timket (Epiphany)', false),
    ('01a2a7ec-221e-7074-960b-18043ac2e38b', 'am', 'ጥምቀት', true),
    ('01a2a7ec-221f-71d1-ae9a-f30aa93667fa', 'en', 'Adwa Victory Day', false),
    ('01a2a7ec-221f-71d1-ae9a-f30aa93667fa', 'am', 'የዓድዋ ድል በዓል', true),
    ('01a2a7ec-2220-72db-ad96-a3356554c12e', 'en', 'Siklet (Good Friday)', false),
    ('01a2a7ec-2220-72db-ad96-a3356554c12e', 'am', 'ስቅለት', true),
    ('01a2a7ec-2221-782e-ac81-ddc638f95f12', 'en', 'Fasika (Easter)', false),
    ('01a2a7ec-2221-782e-ac81-ddc638f95f12', 'am', 'ፋሲካ', true),
    ('01a2a7ec-2222-7d01-8dc9-68ed12c31664', 'en', 'International Labour Day', false),
    ('01a2a7ec-2222-7d01-8dc9-68ed12c31664', 'am', 'የዓለም የሠራተኞች ቀን', true),
    ('01a2a7ec-2223-76d9-ae24-1de49d07aeb2', 'en', 'Patriots'' Victory Day', false),
    ('01a2a7ec-2223-76d9-ae24-1de49d07aeb2', 'am', 'የአርበኞች ድል በዓል', true),
    ('01a2a7ec-2224-77fc-832a-34fa9e2d707f', 'en', 'Downfall of the Derg', false),
    ('01a2a7ec-2224-77fc-832a-34fa9e2d707f', 'am', 'ግንቦት 20', true),
    ('01a2a7ec-2225-7193-b3b0-55a18a47cf12', 'en', 'Eid al-Fitr', false),
    ('01a2a7ec-2225-7193-b3b0-55a18a47cf12', 'am', 'ኢድ አል ፈጥር', true),
    ('01a2a7ec-2226-73b1-b8cc-8f583ac7e52f', 'en', 'Eid al-Adha', false),
    ('01a2a7ec-2226-73b1-b8cc-8f583ac7e52f', 'am', 'ኢድ አል አድሐ', true),
    ('01a2a7ec-2227-7619-99da-3635623512e3', 'en', 'Mawlid', false),
    ('01a2a7ec-2227-7619-99da-3635623512e3', 'am', 'መውሊድ', true);

-- Business hours: ILLUSTRATIVE ONLY, Monday to Friday 08:00 to 17:00 Africa/Addis_Ababa.
-- OPEN-QUESTION (P0.13 PR, "business hours"): operations sets the real hours, including whether
-- Saturday is a business day and whether there is a lunch break (Market Pack item 13).

INSERT INTO business_hours (id, market_id, day_of_week, opens_at, closes_at, illustrative, version, created_at, updated_at) VALUES
    ('01a2a7ec-2228-7ae3-a38a-b66e1cc252f3', '01a2a257-e900-707e-b680-b0b449442485', 1, '08:00', '17:00', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-2229-79e4-ad13-907160b2257a', '01a2a257-e900-707e-b680-b0b449442485', 2, '08:00', '17:00', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-222a-76a9-91a0-1082bb85f0a3', '01a2a257-e900-707e-b680-b0b449442485', 3, '08:00', '17:00', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-222b-7540-a4a5-3503a7ab709e', '01a2a257-e900-707e-b680-b0b449442485', 4, '08:00', '17:00', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z'),
    ('01a2a7ec-222c-7e17-9673-7a17bea0a8da', '01a2a257-e900-707e-b680-b0b449442485', 5, '08:00', '17:00', true, 0, '2026-12-24T12:00:00Z', '2026-12-24T12:00:00Z');

-- Legal documents: none seeded. Texts need legal review in each language (Design §13.4 item 12,
-- §19), so the endpoints answer 404 until administrators publish the first versions.
