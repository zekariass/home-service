-- Completion photo consent and the customer's completion confirmation (contracts/openapi/modules/
-- fulfilment.yaml, COMPLETION AND EVIDENCE, setMyCompletionPhotoConsent, confirmMyVisitCompletion;
-- Design §6.1 step 15, §6.5, §7.2; Plan P1.E1b).
--
-- fulfilment_photo_consents: one row per occurrence once a customer decided (no row: nobody decided,
--   no consent). The recipient grants or refuses; the payer of a gift can only refuse, and a refusal
--   by either wins (Q9). Consent can be decided before a provider is confirmed, so it is keyed by the
--   occurrence, not the visit record.
CREATE TABLE fulfilment_photo_consents (
    id                   uuid        PRIMARY KEY,
    market_id            uuid        NOT NULL REFERENCES markets (id),
    occurrence_id        uuid        NOT NULL,
    recipient_granted    boolean,
    recipient_decided_at timestamptz,
    payer_refused        boolean     NOT NULL,
    payer_decided_at     timestamptz,
    version              bigint      NOT NULL,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    UNIQUE (market_id, occurrence_id),
    CONSTRAINT fulfilment_photo_consents_recipient CHECK ((recipient_granted IS NULL) = (recipient_decided_at IS NULL)),
    CONSTRAINT fulfilment_photo_consents_payer CHECK (payer_refused = (payer_decided_at IS NOT NULL))
);

-- When the recipient confirmed the completion (Q10): it changes no status.
ALTER TABLE fulfilment_visits ADD COLUMN customer_confirmed_at timestamptz;
