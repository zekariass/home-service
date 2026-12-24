package com.homeservice.api.scheduling.agreement;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.markets.GeoPoint;

/**
 * An agreement's service-location snapshot (Plan P1.SL): where the service is, as it was when the
 * agreement was made. It never changes; a change of address is a change request (not built yet).
 * Read with {@link AgreementService#serviceLocation} or {@link AgreementService#serviceLocations}.
 * <p>
 * What the assignment module needs from it (assignment.yaml, MODULE DEPENDENCIES, CANDIDATE
 * SEARCH, CUSTOMER DATA IN OFFERS AND JOBS): the {@link #pin} to measure distances from, with
 * PostGIS in assignment's own queries (for example
 * {@code ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography}, in metres on WGS 84,
 * Design §15.4); the {@link #coverageZoneId} for the offer's approximate area and the staff
 * queue; the {@link #timeZone}; and the {@link #address}, which with the zone is booking's
 * {@code ServiceAddress} that MyJobDetails shows from {@code detailsAvailableFrom}.
 * <p>
 * <b>Personal data</b> (Design §7.2, §12.2): the pin and the address locate a customer's home.
 * Never log them, never put them in an event, and show them only where the contract allows (a
 * provider sees the zone and a rounded distance before acceptance, and the address only in the
 * job-details window). {@link #toString} leaves them out, but {@link #pin()} is the markets
 * module's {@link GeoPoint} record, whose own {@code toString} prints the coordinates: never log
 * the pin, or anything holding it, either.
 *
 * @param agreementId the agreement
 * @param pin the map pin, WGS 84 decimal degrees, exactly as stored
 * @param coverageZoneId the coverage zone of the agreement's market the pin falls in (markets
 * {@code CoverageZoneView})
 * @param timeZone the IANA time zone of the service location (the agreement's)
 * @param address one value per address-field key of the market's address schema, in display order,
 * the pin's field included ({@code "latitude,longitude"}); city and sub-city values are IDs of the
 * markets module's cities and sub-cities
 * @param takenAt when the snapshot was taken: when the agreement was made
 */
public record ServiceLocationView(UUID agreementId, GeoPoint pin, UUID coverageZoneId, ZoneId timeZone,
		Map<String, String> address, Instant takenAt) {

	public ServiceLocationView {
		Objects.requireNonNull(agreementId, "agreementId");
		Objects.requireNonNull(pin, "pin");
		Objects.requireNonNull(coverageZoneId, "coverageZoneId");
		Objects.requireNonNull(timeZone, "timeZone");
		address = Collections.unmodifiableMap(new LinkedHashMap<>(address));
		Objects.requireNonNull(takenAt, "takenAt");
	}

	/** Leaves out the pin and the address values, which are personal data. */
	@Override
	public String toString() {
		return "ServiceLocationView[agreementId=" + this.agreementId + ", coverageZoneId=" + this.coverageZoneId
				+ ", timeZone=" + this.timeZone + ", fields=" + this.address.keySet() + ", takenAt=" + this.takenAt
				+ "]";
	}

}
