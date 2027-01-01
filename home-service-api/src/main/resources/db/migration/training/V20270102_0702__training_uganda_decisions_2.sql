-- Uganda's certification grace period and certification languages (Plan P1.T1-decisions-2;
-- training.yaml "PATH CHANGES AND RETIRED MODULES", Q12 and TrainingSettings).
-- Training Q14, DECIDED by the owner on 2026-12-31 (docs/DECISION_REGISTER.md, "Training"): "keep
-- them, with a 90-day grace period to take any new required module". 90 days is the register's
-- accepted value.
-- Training Q12, DECIDED on the same day: the languages every module must be in, each reviewed by a
-- native speaker, to count for certification: English, the market's only language (the register
-- names Amharic and English for Ethiopia; Uganda offers English only). Each is one of the market's
-- languages.
-- Both are this market's configuration and ILLUSTRATIVE (Design §5.2) like the rest of the row,
-- which keeps illustrative = true for its other values (Q2 and Q4 are still placeholders).

UPDATE training_settings
SET certification_grace_days = 90,
    certification_languages = '["en"]',
    version = version + 1,
    updated_at = '2027-01-02T07:02:00Z'
WHERE id = '01a2cb8a-c900-7002-8a00-7c1a4e0d0002';
