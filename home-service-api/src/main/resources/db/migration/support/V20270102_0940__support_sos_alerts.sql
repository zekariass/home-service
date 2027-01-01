-- Provider SOS alerts (Plan P1.G3; support.yaml PROVIDER SOS; Design §12.3: "an SOS button in the
-- provider app that alerts the ops live board with location"). IDs, codes and times, the latest
-- location fix while it is kept, and the resolution note (free text, kept here where it can be
-- erased; never logged, never in events, the status history or the audit log).
CREATE TABLE sos_alerts (
    id                      uuid         PRIMARY KEY,
    market_id               uuid         NOT NULL REFERENCES markets (id),
    -- The signed-in provider account that raised it: the natural key (one unresolved alert each).
    provider_account_id     uuid         NOT NULL,
    -- The account's provider record when it has one (it may not have applied yet).
    provider_id             uuid,
    -- The visit the provider said they were at, kept only when it is one of their current visits.
    occurrence_id           uuid,
    status                  varchar(16)  NOT NULL CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    raised_at               timestamptz  NOT NULL,
    last_raised_at          timestamptz,
    -- Still OPEN sosEscalateAfterMinutes after the raise (timer support.sos-escalation:<id>, Q14).
    escalated               boolean      NOT NULL,
    -- The latest fix, rounded to sosCoordinateDecimalPlaces (at most 6). The coordinates are deleted
    -- sosLocationRetentionDays after RESOLVED (Q7); the accuracy and the times stay as evidence.
    latitude                numeric(8,6) CHECK (latitude BETWEEN -90 AND 90),
    longitude               numeric(9,6) CHECK (longitude BETWEEN -180 AND 180),
    accuracy_metres         integer      CHECK (accuracy_metres >= 0),
    fixed_at                timestamptz,
    received_at             timestamptz,
    location_retained_until timestamptz,
    location_deleted_at     timestamptz,
    acknowledged_at         timestamptz,
    acknowledged_by         uuid,
    resolved_at             timestamptz,
    resolved_by             uuid,
    -- ILLUSTRATIVE codes (Q9).
    outcome                 varchar(32)  CHECK (outcome IN ('PROVIDER_SAFE', 'HELP_SENT', 'EMERGENCY_SERVICES_CALLED',
                                                            'FALSE_ALARM')),
    resolution_note         varchar(500) CHECK (char_length(resolution_note) >= 1),
    case_id                 uuid,
    version                 bigint       NOT NULL,
    created_at              timestamptz  NOT NULL,
    updated_at              timestamptz  NOT NULL,
    CONSTRAINT sos_alerts_coordinates_together CHECK ((latitude IS NULL) = (longitude IS NULL)),
    CONSTRAINT sos_alerts_fix_times CHECK ((fixed_at IS NULL) = (received_at IS NULL)
        AND (latitude IS NULL OR fixed_at IS NOT NULL)),
    CONSTRAINT sos_alerts_acknowledged CHECK ((acknowledged_at IS NULL) = (acknowledged_by IS NULL)),
    CONSTRAINT sos_alerts_resolved CHECK (
        (status = 'RESOLVED') = (resolved_at IS NOT NULL)
        AND (resolved_at IS NULL) = (resolved_by IS NULL)
        AND (resolved_at IS NULL) = (outcome IS NULL)
        AND (resolved_at IS NULL) = (location_retained_until IS NULL)),
    CONSTRAINT sos_alerts_location_deleted CHECK (location_deleted_at IS NULL OR latitude IS NULL)
);

-- At most one alert per provider account that is not RESOLVED: two raises at the same moment meet
-- this index, and the second reads the winner's alert (support.yaml, ONE UNRESOLVED ALERT PER
-- PROVIDER).
CREATE UNIQUE INDEX sos_alerts_one_unresolved ON sos_alerts (market_id, provider_account_id)
    WHERE status <> 'RESOLVED';
-- The live board's list: unresolved alerts first.
CREATE INDEX sos_alerts_board ON sos_alerts (market_id, status, raised_at);

-- When each staff user's reads of an alert's coordinates were last recorded in the AuditLog
-- (support.sos-location.read), so the board's polling records a read at most once per staff user and
-- alert per sosLocationAccessAuditMinutes (an API limit, 60). No coordinates.
CREATE TABLE sos_location_reads (
    alert_id      uuid        NOT NULL REFERENCES sos_alerts (id) ON DELETE CASCADE,
    staff_user_id uuid        NOT NULL,
    market_id     uuid        NOT NULL REFERENCES markets (id),
    audited_at    timestamptz NOT NULL,
    PRIMARY KEY (alert_id, staff_user_id)
);
