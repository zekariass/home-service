-- Ethiopia's quiz retake rules (Plan P1.T1-decisions; training.yaml "QUIZZES", RETAKES and
-- TrainingSettings). Training Q3, DECIDED by the owner on 2026-12-31 (docs/DECISION_REGISTER.md,
-- "Training"): "3 retakes, then a 24-hour wait". After the first attempt and 3 retakes have all
-- failed, the next attempt waits 24 hours after the last of them; then the count starts again.
-- The values are this market's configuration, ILLUSTRATIVE (Design §5.2) like the rest of the row,
-- which keeps illustrative = true for its other values (Q2 and Q4 are still placeholders).

UPDATE training_settings
SET quiz_retake_limit = 3,
    quiz_retake_wait_hours = 24,
    version = version + 1,
    updated_at = '2027-01-02T03:20:00Z'
WHERE id = '01a2cb8a-c900-7001-8a00-7c1a4e0d0001';
