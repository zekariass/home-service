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

import com.homeservice.api.fulfilment.NoAccessReason;
import com.homeservice.api.fulfilment.NoAccessReportStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The lead's no-access report on a visit (table {@code fulfilment_no_access_reports}). Its status
 * changes only through the no-access report transition table. The note is free text: never logged.
 */
@Entity
@Table(name = "fulfilment_no_access_reports")
public class NoAccessReportEntity extends MarketScopedEntity {

	@Column(name = "visit_id", nullable = false, updatable = false)
	private UUID visitId;

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "reason", nullable = false, length = 32, updatable = false)
	private NoAccessReason reason;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 16)
	private NoAccessReportStatus status;

	@Column(name = "reported_at", nullable = false, updatable = false)
	private Instant reportedAt;

	@Column(name = "recorded_at", updatable = false)
	private @Nullable Instant recordedAt;

	@Column(name = "gps_fix_id", updatable = false)
	private @Nullable UUID gpsFixId;

	@Column(name = "note", length = 500)
	private @Nullable String note;

	@Column(name = "decided_by_staff_id")
	private @Nullable UUID decidedByStaffId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	/** For JPA. */
	protected NoAccessReportEntity() {
		this.visitId = new UUID(0, 0);
		this.providerId = new UUID(0, 0);
		this.reason = NoAccessReason.OTHER;
		this.status = NoAccessReportStatus.PENDING;
		this.reportedAt = Instant.EPOCH;
	}

	/** A PENDING report of the lead. */
	public NoAccessReportEntity(UUID visitId, UUID providerId, NoAccessReason reason, Instant reportedAt,
			@Nullable Instant recordedAt, @Nullable UUID gpsFixId, @Nullable String note) {
		this.visitId = Objects.requireNonNull(visitId, "visitId");
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.reason = Objects.requireNonNull(reason, "reason");
		this.status = NoAccessReportStatus.PENDING;
		this.reportedAt = Objects.requireNonNull(reportedAt, "reportedAt");
		this.recordedAt = recordedAt;
		this.gpsFixId = gpsFixId;
		this.note = note;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getVisitId() {
		return this.visitId;
	}

	public UUID getProviderId() {
		return this.providerId;
	}

	public NoAccessReason getReason() {
		return this.reason;
	}

	public NoAccessReportStatus getStatus() {
		return this.status;
	}

	public Instant getReportedAt() {
		return this.reportedAt;
	}

	public @Nullable Instant getRecordedAt() {
		return this.recordedAt;
	}

	public @Nullable UUID getGpsFixId() {
		return this.gpsFixId;
	}

	public @Nullable String getNote() {
		return this.note;
	}

	public @Nullable UUID getDecidedByStaffId() {
		return this.decidedByStaffId;
	}

	public @Nullable Instant getDecidedAt() {
		return this.decidedAt;
	}

	/** Stores staff's decision, the status the transition table gave. */
	public void decide(NoAccessReportStatus status, UUID staffUserId, Instant at) {
		this.status = Objects.requireNonNull(status, "status");
		this.decidedByStaffId = Objects.requireNonNull(staffUserId, "staffUserId");
		this.decidedAt = Objects.requireNonNull(at, "at");
	}

	/** Stores the system's withdrawal, the status the transition table gave. */
	public void withdraw(NoAccessReportStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

}
