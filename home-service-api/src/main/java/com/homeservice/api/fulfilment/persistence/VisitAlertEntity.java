package com.homeservice.api.fulfilment.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.fulfilment.VisitAlertKind;
import com.homeservice.api.fulfilment.VisitAlertOutcome;
import com.homeservice.api.fulfilment.VisitAlertStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A visit alert for operations (table {@code fulfilment_visit_alerts}). Its status changes only
 * through the visit alert transition table; its version is the alert's lockVersion.
 */
@Entity
@Table(name = "fulfilment_visit_alerts")
public class VisitAlertEntity extends MarketScopedEntity {

	@Column(name = "visit_id", nullable = false, updatable = false)
	private UUID visitId;

	@Column(name = "occurrence_id", nullable = false, updatable = false)
	private UUID occurrenceId;

	@Enumerated(EnumType.STRING)
	@Column(name = "kind", nullable = false, length = 32, updatable = false)
	private VisitAlertKind kind;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 16)
	private VisitAlertStatus status;

	@Column(name = "raised_at", nullable = false, updatable = false)
	private Instant raisedAt;

	@Column(name = "acknowledged_at")
	private @Nullable Instant acknowledgedAt;

	@Column(name = "acknowledged_by")
	private @Nullable UUID acknowledgedBy;

	@Column(name = "resolved_at")
	private @Nullable Instant resolvedAt;

	@Column(name = "resolved_by")
	private @Nullable UUID resolvedBy;

	@Enumerated(EnumType.STRING)
	@Column(name = "outcome", length = 32)
	private @Nullable VisitAlertOutcome outcome;

	@Column(name = "note", length = 500)
	private @Nullable String note;

	/** For JPA. */
	protected VisitAlertEntity() {
		this.visitId = new UUID(0, 0);
		this.occurrenceId = new UUID(0, 0);
		this.kind = VisitAlertKind.LATE_CHECK_IN;
		this.status = VisitAlertStatus.OPEN;
		this.raisedAt = Instant.EPOCH;
	}

	/** A new alert, OPEN. */
	public VisitAlertEntity(UUID visitId, UUID occurrenceId, VisitAlertKind kind, Instant raisedAt) {
		this.visitId = Objects.requireNonNull(visitId, "visitId");
		this.occurrenceId = Objects.requireNonNull(occurrenceId, "occurrenceId");
		this.kind = Objects.requireNonNull(kind, "kind");
		this.status = VisitAlertStatus.OPEN;
		this.raisedAt = Objects.requireNonNull(raisedAt, "raisedAt");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getVisitId() {
		return this.visitId;
	}

	public UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	public VisitAlertKind getKind() {
		return this.kind;
	}

	public VisitAlertStatus getStatus() {
		return this.status;
	}

	public Instant getRaisedAt() {
		return this.raisedAt;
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

	public @Nullable VisitAlertOutcome getOutcome() {
		return this.outcome;
	}

	public @Nullable String getNote() {
		return this.note;
	}

	/** Stores the ACKNOWLEDGED status the transition table gave. */
	public void acknowledge(VisitAlertStatus to, UUID staffUserId, Instant at) {
		this.status = Objects.requireNonNull(to, "to");
		this.acknowledgedBy = Objects.requireNonNull(staffUserId, "staffUserId");
		this.acknowledgedAt = Objects.requireNonNull(at, "at");
	}

	/**
	 * Stores the RESOLVED status the transition table gave.
	 * @param staffUserId null when the system resolved it
	 */
	public void resolve(VisitAlertStatus to, VisitAlertOutcome outcome, @Nullable UUID staffUserId, Instant at,
			@Nullable String note) {
		this.status = Objects.requireNonNull(to, "to");
		this.outcome = Objects.requireNonNull(outcome, "outcome");
		this.resolvedBy = staffUserId;
		this.resolvedAt = Objects.requireNonNull(at, "at");
		this.note = note;
	}

}
