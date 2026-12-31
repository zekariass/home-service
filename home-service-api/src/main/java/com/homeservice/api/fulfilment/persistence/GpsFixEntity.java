package com.homeservice.api.fulfilment.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.fulfilment.GpsFixSource;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A GPS fix of a visit (table {@code fulfilment_gps_fixes}; GPS FIXES). The coordinates are personal
 * data: rounded before they are stored, deleted at {@code retainedUntil}, never logged
 * ({@link #toString} leaves them out).
 */
@Entity
@Table(name = "fulfilment_gps_fixes")
public class GpsFixEntity extends MarketScopedEntity {

	@Column(name = "visit_id", nullable = false, updatable = false)
	private UUID visitId;

	@Enumerated(EnumType.STRING)
	@Column(name = "source", nullable = false, length = 32, updatable = false)
	private GpsFixSource source;

	@Column(name = "latitude", precision = 9, scale = 6)
	private @Nullable BigDecimal latitude;

	@Column(name = "longitude", precision = 10, scale = 6)
	private @Nullable BigDecimal longitude;

	@Column(name = "distance_meters", nullable = false, updatable = false)
	private int distanceMeters;

	@Column(name = "accuracy_meters", nullable = false, updatable = false)
	private int accuracyMeters;

	@Column(name = "fixed_at", nullable = false, updatable = false)
	private Instant fixedAt;

	@Column(name = "received_at", nullable = false, updatable = false)
	private Instant receivedAt;

	@Column(name = "delayed", nullable = false, updatable = false)
	private boolean delayed;

	@Column(name = "retained_until", nullable = false)
	private Instant retainedUntil;

	@Column(name = "purged_at")
	private @Nullable Instant purgedAt;

	/** For JPA. */
	protected GpsFixEntity() {
		this.visitId = new UUID(0, 0);
		this.source = GpsFixSource.CHECK_IN;
		this.fixedAt = Instant.EPOCH;
		this.receivedAt = Instant.EPOCH;
		this.retainedUntil = Instant.EPOCH;
	}

	/** A fix as stored: coordinates already rounded, distance and accuracy in whole metres. */
	public GpsFixEntity(UUID visitId, GpsFixSource source, BigDecimal latitude, BigDecimal longitude, int distanceMeters,
			int accuracyMeters, Instant fixedAt, Instant receivedAt, boolean delayed, Instant retainedUntil) {
		this.visitId = Objects.requireNonNull(visitId, "visitId");
		this.source = Objects.requireNonNull(source, "source");
		this.latitude = Objects.requireNonNull(latitude, "latitude");
		this.longitude = Objects.requireNonNull(longitude, "longitude");
		this.distanceMeters = distanceMeters;
		this.accuracyMeters = accuracyMeters;
		this.fixedAt = Objects.requireNonNull(fixedAt, "fixedAt");
		this.receivedAt = Objects.requireNonNull(receivedAt, "receivedAt");
		this.delayed = delayed;
		this.retainedUntil = Objects.requireNonNull(retainedUntil, "retainedUntil");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getVisitId() {
		return this.visitId;
	}

	public GpsFixSource getSource() {
		return this.source;
	}

	public @Nullable BigDecimal getLatitude() {
		return this.latitude;
	}

	public @Nullable BigDecimal getLongitude() {
		return this.longitude;
	}

	public int getDistanceMeters() {
		return this.distanceMeters;
	}

	public int getAccuracyMeters() {
		return this.accuracyMeters;
	}

	public Instant getFixedAt() {
		return this.fixedAt;
	}

	public Instant getReceivedAt() {
		return this.receivedAt;
	}

	public boolean isDelayed() {
		return this.delayed;
	}

	public Instant getRetainedUntil() {
		return this.retainedUntil;
	}

	public @Nullable Instant getPurgedAt() {
		return this.purgedAt;
	}

	/** Whether the coordinates are still kept. */
	public boolean coordinatesKept() {
		return this.purgedAt == null;
	}

	/** Brings the deletion of the coordinates forward (never later). */
	public void retainUntil(Instant until) {
		if (until.isBefore(this.retainedUntil)) {
			this.retainedUntil = until;
		}
	}

	/** Deletes the coordinates; the distance, accuracy and times stay as evidence. */
	public void purge(Instant at) {
		if (this.purgedAt == null) {
			this.latitude = null;
			this.longitude = null;
			this.purgedAt = Objects.requireNonNull(at, "at");
		}
	}

	@Override
	public String toString() {
		return "GpsFixEntity[id=" + getId() + ", visitId=" + this.visitId + "]";
	}

}
