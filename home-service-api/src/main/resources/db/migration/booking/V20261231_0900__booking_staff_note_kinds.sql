-- Every staff reason is a staff note (P1.A1a follow-ups of #84; Design §12.2, §15.5; contract
-- booking.yaml declineRequest and withdrawOffer).
--
-- PERSONAL DATA: the reasons operators give when they decline a request or withdraw an offer
-- version can hold what the customer said. Like the reasons of the on-behalf operations, they are
-- kept on request_staff_notes, which can be erased, and the append-only status history and audit
-- log carry only a reference to the note.
-- OPEN-QUESTION (P1.A1b, Q-A1b-4, https://github.com/zekariass/home-service/issues/72): how long
-- staff notes are kept, and how an erasure request reaches them, is not settled.

ALTER TABLE request_staff_notes DROP CONSTRAINT request_staff_notes_kind_check;
ALTER TABLE request_staff_notes ADD CONSTRAINT request_staff_notes_kind_check
    CHECK (kind IN ('CHANGE', 'WITHDRAWAL', 'DECLINE', 'OFFER_WITHDRAWAL'));

-- Not blank, Unicode-aware as the application's check (StaffNotes): btrim only removed ASCII
-- spaces, so a reason of no-break or zero-width spaces passed. The text must hold a character
-- that is not whitespace, a control or format character, or a space separator.
ALTER TABLE request_staff_notes DROP CONSTRAINT request_staff_notes_text_check;
ALTER TABLE request_staff_notes ADD CONSTRAINT request_staff_notes_text_check
    CHECK (text ~ '[^[:space:][:cntrl:]\u00a0\u00ad\u1680\u180e\u2000-\u200f\u2028-\u202f\u205f-\u206f\u3000\ufeff]');

ALTER TABLE request_staff_notes ADD CONSTRAINT request_staff_notes_id_market UNIQUE (id, market_id);

-- An offer version withdrawn by staff refers to the note with the internal reason instead of
-- holding the text. Before launch no environment holds real withdrawal reasons; those stored in
-- development databases are dropped with the column (the status history kept them).
ALTER TABLE offer_versions ADD COLUMN withdrawal_note_id uuid;
ALTER TABLE offer_versions ADD CONSTRAINT offer_versions_withdrawal_note
    FOREIGN KEY (withdrawal_note_id, market_id) REFERENCES request_staff_notes (id, market_id);
ALTER TABLE offer_versions DROP COLUMN withdrawal_reason;
