-- Ethiopia's certification grace period (Plan P1.T1-decisions-2; training.yaml "PATH CHANGES AND
-- RETIRED MODULES" and TrainingSettings). Training Q14, DECIDED by the owner on 2026-12-31
-- (docs/DECISION_REGISTER.md, "Training"): "keep them, with a 90-day grace period to take any new
-- required module". 90 days is the register's accepted value, this market's configuration, and
-- ILLUSTRATIVE (Design §5.2) like the rest of the row, which keeps illustrative = true for its
-- other values (Q2 and Q4 are still placeholders).

UPDATE training_settings
SET certification_grace_days = 90,
    version = version + 1,
    updated_at = '2027-01-02T05:03:00Z'
WHERE id = '01a2cb8a-c900-7001-8a00-7c1a4e0d0001';
