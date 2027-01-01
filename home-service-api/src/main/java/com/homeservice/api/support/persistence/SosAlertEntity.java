package com.homeservice.api.support.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A provider's SOS alert (support.yaml AdminSosAlert). Its status changes only through the support
 * module's transition table, with named mutators. The coordinates are personal data: no
 * {@code toString} shows them, or the resolution note.
 */
@Entity
@Table(name = "sos_alerts")
public class SosAlertEntity extends MarketScopedEntity {

	@Column(name = "provider_account_id", nullable = false, updatable = false)
	private UUID providerAccountId;

	@Column(name = "provider_id", updatable = false)
	private @Nullable UUID providerId;

	@Column(name = "occurrence_id", updatable = false)
	private @Nullable UUID occurrenceId;

	@Column(name = "status", nullable = false)
	private String status;

	@Column(name = "raised_at", nullable = false, updatable = false)
	private Instant raisedAt;

	@Column(name = "last_raised_at")
	private @Nullable Instant lastRaisedAt;

	@Column(name = "escalated", nullable = false)
	private boolean escalated;

	@Column(name = "latitude")
	private @Nullable BigDecimal latitude;

	@Column(name = "longitude")
	private @Nullable BigDecimal longitude;

	@Column(name = "accuracy_metres")
	private @Nullable Integer accuracyMetres;

	@Column(name = "fixed_at")
	private @Nullable Instant fixedAt;

	@Column(name = "received_at")
	private @Nullable Instant receivedAt;

	@Column(name = "location_retained_until")
	private @Nullable Instant locationRetainedUntil;

	@Column(name = "location_deleted_at")
	private @Nullable Instant locationDeletedAt;

	@Column(name = "acknowledged_at")
	private @Nullable Instant acknowledgedAt;

	@Column(name = "acknowledged_by")
	private @Nullable UUID acknowledgedBy;

	@Column(name = "resolved_at")
	private @Nullable Instant resolvedAt;

	@Column(name = "resolved_by")
	private @Nullable UUID resolvedBy;

	@Column(name = "outcome")
	private @Nullable String outcome;

	@Column(name = "resolution_note")
	private @Nullable String resolutionNote;

	@Column(name = "case_id")
	private @Nullable UUID caseId;

	protected SosAlertEntity() {
	}

	/** A new OPEN alert, without a fix yet. */
	public SosAlertEntity(UUID providerAccountId, @Nullable UUID providerId, @Nullable UUID occurrenceId,
			Instant raisedAt) {
		this.providerAccountId = providerAccountId;
		this.providerId = providerId;
		this.occurrenceId = occurrenceId;
		this.raisedAt = raisedAt;
		this.status = "OPEN";
		this.escalated = false;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "not persisted yet");
	}

	/**
	 * Stores a fix, already rounded, when it is newer than the stored one (or there is none): a
	 * retried older request never moves the location back. An alert whose location was deleted
	 * takes none.
	 * @return whether it was stored
	 */
	public boolean offerFix(BigDecimal latitude, BigDecimal longitude, @Nullable Integer accuracyMetres,
			Instant fixedAt, Instant receivedAt) {
		if (this.locationDeletedAt != null || (this.fixedAt != null && !fixedAt.isAfter(this.fixedAt))) {
			return false;
		}
		this.latitude = latitude;
		this.longitude = longitude;
		this.accuracyMetres = accuracyMetres;
		this.fixedAt = fixedAt;
		this.receivedAt = receivedAt;
		return true;
	}

	/** The provider pressed the button again while the alert is not RESOLVED. */
	public void raisedAgain(Instant at) {
		this.lastRaisedAt = at;
	}

	/** Still OPEN when the escalation time came (Q14). */
	public void escalate() {
		this.escalated = true;
	}

	public void moveTo(String status) {
		this.status = status;
	}

	public void acknowledge(UUID staffUserId, Instant at) {
		this.acknowledgedBy = staffUserId;
		this.acknowledgedAt = at;
	}

	public void resolve(String outcome, @Nullable String note, @Nullable UUID caseId, UUID staffUserId, Instant at,
			Instant locationRetainedUntil) {
		this.outcome = outcome;
		this.resolutionNote = note;
		this.caseId = caseId;
		this.resolvedBy = staffUserId;
		this.resolvedAt = at;
		this.locationRetainedUntil = locationRetainedUntil;
	}

	/** Deletes the coordinates (Q7); the accuracy and the times stay as evidence. */
	public void deleteLocation(Instant at) {
		this.latitude = null;
		this.longitude = null;
		this.locationDeletedAt = at;
	}

	public boolean hasLocation() {
		return this.latitude != null && this.longitude != null;
	}

	public UUID getProviderAccountId() {
		return this.providerAccountId;
	}

	public @Nullable UUID getProviderId() {
		return this.providerId;
	}

	public @Nullable UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	public String getStatus() {
		return this.status;
	}

	public Instant getRaisedAt() {
		return this.raisedAt;
	}

	public @Nullable Instant getLastRaisedAt() {
		return this.lastRaisedAt;
	}

	public boolean isEscalated() {
		return this.escalated;
	}

	public @Nullable BigDecimal getLatitude() {
		return this.latitude;
	}

	public @Nullable BigDecimal getLongitude() {
		return this.longitude;
	}

	public @Nullable Integer getAccuracyMetres() {
		return this.accuracyMetres;
	}

	public @Nullable Instant getFixedAt() {
		return this.fixedAt;
	}

	public @Nullable Instant getReceivedAt() {
		return this.receivedAt;
	}

	public @Nullable Instant getLocationRetainedUntil() {
		return this.locationRetainedUntil;
	}

	public @Nullable Instant getLocationDeletedAt() {
		return this.locationDeletedAt;
	}

	public @Nullable Instant getAcknowledgedAt() {
		return this.acknowledgedAt;
	}

	public @Nullable UUID getAcknowledgedBy() {
		return this.acknowledgedBy;
	}

	public @Nullable Instant getResolvedAt() {
		return this.resolvedAt;
	}

	public @Nullable UUID getResolvedBy() {
		return this.resolvedBy;
	}

	public @Nullable String getOutcome() {
		return this.outcome;
	}

	public @Nullable String getResolutionNote() {
		return this.resolutionNote;
	}

	public @Nullable UUID getCaseId() {
		return this.caseId;
	}

	@Override
	public String toString() {
		return "SosAlertEntity[id=" + getId() + ", status=" + this.status + "]";
	}

}
