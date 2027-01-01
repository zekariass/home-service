-- Ratings and feedback (contracts/openapi/modules/fulfilment.yaml, RATINGS AND FEEDBACK,
-- createMyVisitRating, getMyVisitRating, listAdminRatings, moderateAdminRating,
-- getMyProviderRatingSummary; Design §6.7, §7.2, §12.1, §18; Plan P1.E1b).
--
-- fulfilment_ratings: one rating per visit, by the recipient customer, never edited or deleted.
--   Its visibility is a status domain of its own (VISIBLE, HIDDEN) with StatusHistory.
--   visit_completed_at: the visit's completion, copied for the summary's period.
--   feedback: the customer's written feedback. Personal data: free text, staff-visible only, erasable
--     (set to NULL on a data-subject request), never logged, never in events, StatusHistory or the
--     AuditLog. The other columns are the minimum the contract needs.
--   moderation_note: staff's note on the last moderation; free text, erasable, never logged.
CREATE TABLE fulfilment_ratings (
    id                    uuid          PRIMARY KEY,
    market_id             uuid          NOT NULL REFERENCES markets (id),
    visit_id              uuid          NOT NULL,
    occurrence_id         uuid          NOT NULL,
    customer_id           uuid          NOT NULL,
    overall               smallint      NOT NULL CHECK (overall BETWEEN 1 AND 5),
    feedback              varchar(1000),
    submitted_at          timestamptz   NOT NULL,
    visit_completed_at    timestamptz   NOT NULL,
    visibility            varchar(16)   NOT NULL CHECK (visibility IN ('VISIBLE', 'HIDDEN')),
    moderated_by_staff_id uuid,
    moderated_at          timestamptz,
    moderation_reason     varchar(32)   CHECK (moderation_reason IN ('ABUSIVE', 'CONTAINS_PERSONAL_DATA',
                              'NOT_ABOUT_THE_VISIT', 'RESTORED_AFTER_REVIEW', 'OTHER')),
    moderation_note       varchar(500),
    version               bigint        NOT NULL,
    created_at            timestamptz   NOT NULL,
    updated_at            timestamptz   NOT NULL,
    UNIQUE (id, market_id),
    UNIQUE (market_id, occurrence_id),
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id),
    CONSTRAINT fulfilment_ratings_moderated CHECK ((moderated_by_staff_id IS NULL) = (moderated_at IS NULL)
        AND (moderated_at IS NULL) = (moderation_reason IS NULL))
);

CREATE INDEX fulfilment_ratings_newest ON fulfilment_ratings (market_id, submitted_at DESC, id DESC);

-- The rating's aspect scores: codes of the market's rating aspects, each at most once.
CREATE TABLE fulfilment_rating_aspects (
    rating_id   uuid        NOT NULL,
    market_id   uuid        NOT NULL REFERENCES markets (id),
    aspect_code varchar(40) NOT NULL CHECK (aspect_code ~ '^[a-z][a-z0-9_-]{0,39}$'),
    score       smallint    NOT NULL CHECK (score BETWEEN 1 AND 5),
    PRIMARY KEY (rating_id, aspect_code),
    FOREIGN KEY (rating_id, market_id) REFERENCES fulfilment_ratings (id, market_id)
);

-- The providers a rating counts for: the lead, and the helpers recorded present (Q17).
CREATE TABLE fulfilment_rating_providers (
    rating_id   uuid NOT NULL,
    market_id   uuid NOT NULL REFERENCES markets (id),
    provider_id uuid NOT NULL,
    PRIMARY KEY (rating_id, provider_id),
    FOREIGN KEY (rating_id, market_id) REFERENCES fulfilment_ratings (id, market_id)
);

CREATE INDEX fulfilment_rating_providers_provider ON fulfilment_rating_providers (market_id, provider_id);

-- Each provider's published averages (the overall one has aspect_code ''), as last published at a
-- publication slot, and the ratings that contributed to each. A batch is the symmetric difference
-- between these contributors and the ones that would count now, so a hide and a restore between two
-- publications cancel out. Only the publication timer's handler writes these.
CREATE TABLE fulfilment_rating_summaries (
    market_id         uuid        NOT NULL REFERENCES markets (id),
    provider_id       uuid        NOT NULL,
    aspect_code       varchar(40) NOT NULL CHECK (aspect_code = '' OR aspect_code ~ '^[a-z][a-z0-9_-]{0,39}$'),
    contributor_count integer     NOT NULL CHECK (contributor_count >= 0),
    score_sum         bigint      NOT NULL CHECK (score_sum >= 0),
    published_on      date        NOT NULL,
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    PRIMARY KEY (market_id, provider_id, aspect_code)
);

CREATE TABLE fulfilment_rating_summary_contributors (
    market_id   uuid        NOT NULL REFERENCES markets (id),
    provider_id uuid        NOT NULL,
    aspect_code varchar(40) NOT NULL,
    rating_id   uuid        NOT NULL,
    PRIMARY KEY (market_id, provider_id, aspect_code, rating_id),
    FOREIGN KEY (rating_id, market_id) REFERENCES fulfilment_ratings (id, market_id)
);
