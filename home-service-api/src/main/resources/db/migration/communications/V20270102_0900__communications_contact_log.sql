-- The contact log and follow-up tasks (Design §8.4, §8.5; communications.yaml CONTACT LOG and
-- FOLLOW-UP TASKS). Both name one record of another module by type and ID, as the status history
-- does, so neither has a foreign key to that record: the owning module's TimelineSource decides
-- whether it exists and who may see it.
--
-- Free text (a contact's summary, a task's next action and completion note) is kept only here,
-- where it can be erased (set to NULL): never in the status history, the audit log, events or logs.
-- No phone number or conversation reference is stored (communications.yaml Q2).

CREATE TABLE communication_contacts (
    id                      uuid         PRIMARY KEY,
    market_id               uuid         NOT NULL REFERENCES markets (id),
    record_type             varchar(64)  NOT NULL CHECK (record_type ~ '^[a-z]+\.[a-z-]+$'),
    record_id               uuid         NOT NULL,
    channel                 varchar(20)  NOT NULL
        CHECK (channel IN ('PHONE', 'SMS', 'WHATSAPP', 'TELEGRAM', 'EMAIL', 'IN_PERSON', 'NOTE')),
    direction               varchar(10)  CHECK (direction IN ('INBOUND', 'OUTBOUND')),
    participant_type        varchar(10)  CHECK (participant_type IN ('CUSTOMER', 'PROVIDER', 'OTHER')),
    participant_id          uuid,
    outcome                 varchar(30)  CHECK (outcome IN ('REACHED', 'NO_ANSWER', 'BUSY', 'CALL_BACK_REQUESTED',
        'PROVIDER_ACCEPTED', 'PROVIDER_DECLINED', 'CLARIFICATION_NEEDED', 'ESCALATED', 'RESOLVED')),
    occurred_at             timestamptz  NOT NULL,
    recorded_at             timestamptz  NOT NULL,
    -- The staff user responsible (the caller who logged it).
    recorded_by             uuid         NOT NULL,
    -- Erasable free text; NULL once erased (and for a call logged without one).
    summary                 varchar(1000),
    -- The status history entry of the change the contact led to, if any.
    status_history_entry_id uuid,
    -- The caller's Idempotency-Key: a retry with the same key is compared with this row.
    idempotency_key         varchar(64)  NOT NULL,
    version                 bigint       NOT NULL,
    created_at              timestamptz  NOT NULL,
    updated_at              timestamptz  NOT NULL,
    CONSTRAINT communication_contacts_idempotency UNIQUE (market_id, recorded_by, idempotency_key),
    UNIQUE (id, market_id),
    -- A NOTE has no participant, direction or outcome; every other channel has all three.
    CHECK ((channel = 'NOTE') = (direction IS NULL)),
    CHECK ((channel = 'NOTE') = (participant_type IS NULL)),
    CHECK ((channel = 'NOTE') = (outcome IS NULL)),
    -- A customer or provider is named by ID; OTHER never is.
    CHECK ((participant_type IN ('CUSTOMER', 'PROVIDER')) = (participant_id IS NOT NULL))
);

CREATE INDEX communication_contacts_record
    ON communication_contacts (market_id, record_type, record_id, occurred_at DESC, id DESC);

-- A follow-up task: OPEN until someone completes it (communications.follow-up-task in the status
-- history, through the FollowUpTaskLifecycle transition table). Overdue is a fact, not a status.
CREATE TABLE follow_up_tasks (
    id                uuid         PRIMARY KEY,
    market_id         uuid         NOT NULL REFERENCES markets (id),
    record_type       varchar(64)  NOT NULL CHECK (record_type ~ '^[a-z]+\.[a-z-]+$'),
    record_id         uuid         NOT NULL,
    -- Erasable free text; NULL once erased.
    next_action       varchar(200),
    due_at            timestamptz  NOT NULL,
    owner_id          uuid         NOT NULL,
    status            varchar(20)  NOT NULL CHECK (status IN ('OPEN', 'COMPLETED')),
    -- The contact it was created with, if any.
    source_contact_id uuid,
    created_by_type   varchar(10)  NOT NULL CHECK (created_by_type IN ('STAFF', 'SYSTEM')),
    created_by        uuid,
    reassigned_at     timestamptz,
    reassigned_by     uuid,
    completed_at      timestamptz,
    completed_by      uuid,
    -- Erasable free text; NULL once erased, or when none was given.
    completion_note   varchar(500),
    -- The caller's Idempotency-Key of createAdminFollowUpTask; NULL for a task created with a contact.
    idempotency_key   varchar(64),
    version           bigint       NOT NULL,
    created_at        timestamptz  NOT NULL,
    updated_at        timestamptz  NOT NULL,
    CONSTRAINT follow_up_tasks_idempotency UNIQUE (market_id, created_by, idempotency_key),
    -- One task per contact.
    UNIQUE (market_id, source_contact_id),
    FOREIGN KEY (source_contact_id, market_id) REFERENCES communication_contacts (id, market_id),
    CHECK ((created_by_type = 'STAFF') = (created_by IS NOT NULL)),
    CHECK ((status = 'COMPLETED') = (completed_at IS NOT NULL)),
    CHECK ((reassigned_at IS NULL) = (reassigned_by IS NULL))
);

CREATE INDEX follow_up_tasks_due ON follow_up_tasks (market_id, status, due_at, id);

CREATE INDEX follow_up_tasks_owner ON follow_up_tasks (market_id, owner_id, status, due_at, id);

CREATE INDEX follow_up_tasks_record ON follow_up_tasks (market_id, record_type, record_id);
