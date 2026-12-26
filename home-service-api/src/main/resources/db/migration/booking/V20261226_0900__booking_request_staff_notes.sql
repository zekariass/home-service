-- Staff notes on a request (P1.A1b; Design §6.2 assisted journeys, §12.2, §15.5; contract
-- booking.yaml updateAdminRequest and withdrawRequestOnBehalf).
--
-- PERSONAL DATA: the reason an operator gives when they change a request, or withdraw it at the
-- customer's wish, is often what the customer said. It is kept here, on a booking record that can
-- be erased, and never in the append-only status history or audit log: those record only that a
-- reason was given, with this note's ID.
-- OPEN-QUESTION (P1.A1b, Q-A1b-4, https://github.com/zekariass/home-service/issues/72): how long
-- staff notes are kept, and how a data-subject erasure request reaches them, is not settled.
-- Placeholder: kept with the request; nothing deletes them yet.
CREATE TABLE request_staff_notes (
    id          uuid         PRIMARY KEY,
    market_id   uuid         NOT NULL REFERENCES markets (id),
    request_id  uuid         NOT NULL,
    -- What the note is the reason for: a change of the request's details, or its withdrawal.
    kind        varchar(20)  NOT NULL CHECK (kind IN ('CHANGE', 'WITHDRAWAL')),
    text        varchar(500) NOT NULL CHECK (btrim(text) <> ''),
    -- The operator who wrote it (an identity staff user ID; no foreign key, identity's tables are
    -- that module's own).
    staff_id    uuid         NOT NULL,
    version     bigint       NOT NULL,
    created_at  timestamptz  NOT NULL,
    updated_at  timestamptz  NOT NULL,
    FOREIGN KEY (request_id, market_id) REFERENCES service_requests (id, market_id)
);

CREATE INDEX request_staff_notes_request ON request_staff_notes (market_id, request_id, created_at);
