package com.homeservice.api.scheduling.persistence;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Embeddable;

/**
 * Where an agreement's service is, as it was when the agreement was made (Plan P1.SL): the map
 * pin, its coverage zone, the address by field key, and when it was taken. Immutable: the columns
 * are never updated, and the database rejects a change. An agreement without one has all its
 * columns NULL, which JPA reads as no snapshot.
 * <p>
 * Personal data (Design §7.2): the module never logs it. {@link #toString} leaves out the pin and
 * the address.
 */
@Embeddable
public class ServiceLocationSnapshot {

	@Column(name = "service_latitude", updatable = false)
	private double latitude;

	@Column(name = "service_longitude", updatable = false)
	private double longitude;

	@Column(name = "service_zone_id", updatable = false)
	private UUID coverageZoneId;

	@Convert(converter = AddressValuesConverter.class)
	@Column(name = "service_address", updatable = false)
	private Map<String, String> address;

	@Column(name = "service_location_taken_at", updatable = false)
	private Instant takenAt;

	/** For JPA. */
	protected ServiceLocationSnapshot() {
		this.coverageZoneId = new UUID(0, 0);
		this.address = Map.of();
		this.takenAt = Instant.EPOCH;
	}

	/**
	 * @param latitude the map pin's latitude, WGS 84 decimal degrees
	 * @param longitude the map pin's longitude
	 * @param coverageZoneId the coverage zone the pin falls in, of the agreement's market
	 * @param address one value per address-field key, the pin's field included, in display order
	 * @param takenAt when the snapshot was taken
	 */
	public ServiceLocationSnapshot(double latitude, double longitude, UUID coverageZoneId, Map<String, String> address,
			Instant takenAt) {
		this.latitude = latitude;
		this.longitude = longitude;
		this.coverageZoneId = Objects.requireNonNull(coverageZoneId, "coverageZoneId");
		this.address = Collections.unmodifiableMap(new LinkedHashMap<>(address));
		this.takenAt = Objects.requireNonNull(takenAt, "takenAt");
	}

	public double getLatitude() {
		return this.latitude;
	}

	public double getLongitude() {
		return this.longitude;
	}

	public UUID getCoverageZoneId() {
		return this.coverageZoneId;
	}

	/** The address by field key, in display order. Personal data. */
	public Map<String, String> getAddress() {
		return this.address;
	}

	public Instant getTakenAt() {
		return this.takenAt;
	}

	/** Leaves out the pin and the address, which are personal data. */
	@Override
	public String toString() {
		return "ServiceLocationSnapshot[coverageZoneId=" + this.coverageZoneId + ", fields=" + this.address.keySet()
				+ ", takenAt=" + this.takenAt + "]";
	}

}
