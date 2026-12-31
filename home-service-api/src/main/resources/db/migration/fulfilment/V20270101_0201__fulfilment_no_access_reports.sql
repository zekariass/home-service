-- No-access reports (contracts/openapi/modules/fulfilment.yaml, reportMyVisitNoAccess and
-- decideAdminNoAccessReport, "No-access report decision", LATE CANCELLATION, LATE SKIP AND NO ACCESS;
-- Design §7.5, §8.5; Plan P1.E1b). The lead reports that they cannot get in; staff confirm (the
-- occurrence becomes NO_ACCESS) or reject; the system withdraws a PENDING report when the lead checks
-- in after all, is released or replaced, or the occurrence ends otherwise. The status is a domain of
-- its own (PENDING, CONFIRMED, REJECTED, WITHDRAWN) with StatusHistory.
-- gps_fix_id: the optional GPS fix sent with the report (fulfilment_gps_fixes, source
--   NO_ACCESS_REPORT), kept and purged as any fix.
-- note: the provider's note for operations. Free text, erasable, never logged or audited.
-- decided_by_staff_id: who confirmed or rejected it; the staff user who confirmed a no-access may not
--   also resolve its NO_ACCESS_CHARGE_UNDECIDED alert as finance-reviewed.
CREATE TABLE fulfilment_no_access_reports (
    id                  uuid        PRIMARY KEY,
    market_id           uuid        NOT NULL REFERENCES markets (id),
    visit_id            uuid        NOT NULL,
    provider_id         uuid        NOT NULL,
    reason              varchar(32) NOT NULL CHECK (reason IN ('NO_ONE_HOME', 'ENTRY_REFUSED', 'ADDRESS_NOT_FOUND',
                            'OTHER')),
    status              varchar(16) NOT NULL CHECK (status IN ('PENDING', 'CONFIRMED', 'REJECTED', 'WITHDRAWN')),
    reported_at         timestamptz NOT NULL,
    recorded_at         timestamptz,
    gps_fix_id          uuid,
    note                varchar(500),
    decided_by_staff_id uuid,
    decided_at          timestamptz,
    version             bigint      NOT NULL,
    created_at          timestamptz NOT NULL,
    updated_at          timestamptz NOT NULL,
    UNIQUE (id, market_id),
    FOREIGN KEY (visit_id, market_id) REFERENCES fulfilment_visits (id, market_id),
    CONSTRAINT fulfilment_no_access_reports_decided CHECK ((status IN ('CONFIRMED', 'REJECTED'))
        = (decided_by_staff_id IS NOT NULL))
);

-- At most one PENDING report per visit (CONCURRENCY); after a rejection the lead can report again.
CREATE UNIQUE INDEX fulfilment_no_access_reports_one_pending ON fulfilment_no_access_reports (visit_id)
    WHERE status = 'PENDING';
CREATE INDEX fulfilment_no_access_reports_visit ON fulfilment_no_access_reports (market_id, visit_id);
