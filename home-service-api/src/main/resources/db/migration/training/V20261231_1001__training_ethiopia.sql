-- Ethiopia's training settings (Plan P1.T1; training.yaml TrainingSettings). EVERY VALUE HERE IS
-- ILLUSTRATIVE (Design §5.2), a placeholder until the owner decides, and the row says so
-- (illustrative = true):
-- OPEN-QUESTION (P1.T0-C, Q2; https://github.com/zekariass/home-service/pull/94): pass marks and
-- scoring. Placeholder: a pass mark of 80 percent, which a module may override.
-- OPEN-QUESTION (P1.T0-C, Q3): retake limits. Placeholder: no limit (null) and no wait (0 hours).
-- OPEN-QUESTION (P1.T0-C, Q4): whether a quiz taken offline counts. Placeholder: every submitted
-- attempt counts (offline_attempts_count = true); an issued attempt expires after 336 hours (14
-- days); the online submission window, used only when offline attempts do not count, is 60 minutes.
-- The ID is a fixed UUIDv7 value so that every environment has the same row.

INSERT INTO training_settings (id, market_id, quiz_pass_mark_percent, quiz_retake_limit, quiz_retake_wait_hours,
                               quiz_attempt_expiry_hours, offline_attempts_count, online_submission_window_minutes,
                               illustrative, version, created_at, updated_at)
VALUES ('01a2cb8a-c900-7001-8a00-7c1a4e0d0001', '01a2a257-e900-707e-b680-b0b449442485', 80, NULL, 0, 336, true, 60, true, 0,
        '2026-12-31T10:00:00Z', '2026-12-31T10:00:00Z');
