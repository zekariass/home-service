-- Durable, cluster-safe timers (P0.10, Design §15.8): business deadlines such as offer expiry,
-- response windows, SLA escalations and payment reminders. A timer is a row; the timer scheduler
-- claims due rows with SELECT ... FOR UPDATE SKIP LOCKED and a lease, and runs the handler in the
-- same transaction that marks the timer FIRED, so it fires once even with several API instances.
CREATE TABLE shared_timer
(
    id              UUID                     NOT NULL PRIMARY KEY,
    -- The record the timer is about, for example ('booking.offer', <offer id>).
    target_type     TEXT                     NOT NULL,
    target_id       UUID                     NOT NULL,
    -- The registered TimerHandler that runs when the timer is due, for example 'booking.offer.expire'.
    action          TEXT                     NOT NULL,
    -- The market the handler runs in (entered before its transaction): the current market, which
    -- scheduling requires. NULL only for timers scheduled explicitly through Timers.platformWide().
    market_id       UUID,
    -- Small, flat key-value data for the handler. Never personal data.
    payload         JSONB                    NOT NULL DEFAULT '{}'::jsonb,
    -- Optional caller-supplied key that makes scheduling idempotent (Design §15.5).
    idempotency_key TEXT UNIQUE,
    due_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    status          TEXT                     NOT NULL
        CONSTRAINT shared_timer_status_check CHECK (status IN ('SCHEDULED', 'FIRED', 'CANCELLED', 'DEAD')),
    attempts        INT                      NOT NULL DEFAULT 0,
    -- When the next attempt may run: due_at at first, later than that after a failed attempt.
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error      TEXT,
    -- The worker holding the claim, and until when. An expired lease (crashed instance) is reclaimed.
    locked_by       TEXT,
    locked_until    TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    fired_at        TIMESTAMP WITH TIME ZONE,
    cancelled_at    TIMESTAMP WITH TIME ZONE
);
-- The scheduler's poll: scheduled timers by next attempt.
CREATE INDEX shared_timer_due_idx ON shared_timer (next_attempt_at) WHERE status = 'SCHEDULED';
-- Dead timers, for the homeservice.timers.dead gauge and Admin.
CREATE INDEX shared_timer_dead_idx ON shared_timer (id) WHERE status = 'DEAD';
-- Listing and cancelling the timers of one record (Admin, Design §15.8).
CREATE INDEX shared_timer_target_idx ON shared_timer (target_type, target_id);
