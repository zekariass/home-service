-- The service-location snapshot on the agreement (Plan P1.SL, a prerequisite of P1.C1; Design §4.3,
-- §7.2, §13.2, §15.4, §15.7).
--
-- When booking creates the agreement from an accepted offer (P1.A1), scheduling stores where the
-- service is: the map pin, the coverage zone it falls in, the address as the customer gave it, and
-- when the snapshot was taken. The assignment module reads it through AgreementService for the
-- candidate search (distances from the pin) and for job details (assignment.yaml, MODULE
-- DEPENDENCIES and CUSTOMER DATA IN OFFERS AND JOBS). The IANA time zone of the service location is
-- the agreement's existing time_zone column, not repeated here.
--
-- PERSONAL DATA (Design §7.2, §12.2, §15.5): the pin and the address locate a customer's home. The
-- scheduling module does not log them or put them in events, and fixtures and examples use only
-- obviously fake ones. A constraint violation on this table makes the PostgreSQL driver put the
-- failing row in its error detail, and that error is logged; the driver's server error details are
-- suppressed for every connection by the shared task H-3 (logServerErrorDetail=false), not here.
--
-- service_zone_id has no index of its own: nothing looks agreements up by zone yet, and zones are
-- deactivated, never deleted. Add one with the first query that filters by it.
--
-- All columns are NULL for an agreement made before this migration (or without a snapshot): its
-- service location is unknown, and AgreementService answers so. They are either all set or all NULL.
--
-- service_latitude, service_longitude  the map pin, WGS 84 (SRID 4326) decimal degrees, stored
--     exactly as given (double precision, the precision of PostGIS coordinates).
--     OPEN-QUESTION (P1.SL, Q1): the design does not say how precise the stored pin is (whether it
--     is rounded, for privacy or otherwise). Placeholder: stored as booking passes it, unrounded.
-- service_location  the same pin as PostGIS geography, generated from the two columns, for distance
--     and radius queries in metres (Design §15.4). No other module reads this table; it is here so
--     scheduling's own queries can use PostGIS, and so the stored pin is a valid geography.
-- service_zone_id  the coverage zone the pin falls in, from the accepted offer. The composite
--     foreign key keeps it in the agreement's own market (P0.13's same-market key).
-- service_address  the address as one value per field of the market's address schema, by field key
--     (markets AddressSchemaView; booking's ServiceAddress `values`), as a JSON object of strings:
--     the map pin, city, sub-city, woreda, house number, landmark, building, floor and apartment in
--     Ethiopia (Design §13.2). The fields are the market's configuration, not columns, so a market
--     with other address fields (Uganda, §13.3) needs no migration.
-- service_location_taken_at  when the snapshot was taken (the agreement's creation).
--
-- The snapshot never changes once the agreement exists (the trigger below): a change of address is
-- a change request, which is not built yet (Follow-ups of P1.SL).
-- OPEN-QUESTION (P1.SL, Q2): how long the snapshot is kept after the agreement ends (retention,
-- Design §15.5) is not decided. Placeholder: kept with the agreement. A future retention or erasure
-- job that must clear it runs as the table owner and disables the trigger, as for billing's
-- append-only tables.

ALTER TABLE agreements
    ADD COLUMN service_latitude          double precision
        CHECK (service_latitude BETWEEN -90 AND 90),
    ADD COLUMN service_longitude         double precision
        CHECK (service_longitude BETWEEN -180 AND 180),
    ADD COLUMN service_location          geography(Point, 4326)
        GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(service_longitude, service_latitude), 4326)::geography) STORED,
    ADD COLUMN service_zone_id           uuid,
    ADD COLUMN service_address           text
        CHECK (jsonb_typeof(service_address::jsonb) = 'object'),
    ADD COLUMN service_location_taken_at timestamptz;

ALTER TABLE agreements
    ADD CONSTRAINT agreements_service_location_all_or_none CHECK (
        (service_latitude IS NULL AND service_longitude IS NULL AND service_zone_id IS NULL
            AND service_address IS NULL AND service_location_taken_at IS NULL)
        OR (service_latitude IS NOT NULL AND service_longitude IS NOT NULL AND service_zone_id IS NOT NULL
            AND service_address IS NOT NULL AND service_location_taken_at IS NOT NULL)),
    ADD CONSTRAINT agreements_service_zone_same_market
        FOREIGN KEY (service_zone_id, market_id) REFERENCES coverage_zones (id, market_id);

-- The snapshot is taken once, when the agreement is inserted, and never changes afterwards.
CREATE FUNCTION scheduling_agreements_keep_service_location() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF (NEW.service_latitude, NEW.service_longitude, NEW.service_zone_id, NEW.service_address,
        NEW.service_location_taken_at)
       IS DISTINCT FROM
       (OLD.service_latitude, OLD.service_longitude, OLD.service_zone_id, OLD.service_address,
        OLD.service_location_taken_at) THEN
        RAISE EXCEPTION 'agreement %: the service-location snapshot never changes', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER agreements_keep_service_location
    BEFORE UPDATE ON agreements
    FOR EACH ROW EXECUTE FUNCTION scheduling_agreements_keep_service_location();
