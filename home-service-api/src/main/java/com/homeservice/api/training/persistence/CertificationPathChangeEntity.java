package com.homeservice.api.training.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.training.CertificationPathChangeStatus;

/**
 * A proposed change of one skill's certification path (training.yaml CertificationPathChange, Q1
 * maker-checker): the proposed levels as JSON, the path version it was proposed from, who proposed
 * it, and who decided it. Its status changes only through the change lifecycle; the proposed
 * levels never change.
 */
@Entity
@Table(name = "training_certification_path_changes")
public class CertificationPathChangeEntity extends MarketScopedEntity {

	@Column(name = "skill_code", nullable = false, updatable = false)
	private String skillCode;

	@Column(name = "based_on_path_version", nullable = false, updatable = false)
	private int basedOnPathVersion;

	@Column(name = "levels", nullable = false, updatable = false)
	private String levels;

	@Column(name = "note", updatable = false)
	private @Nullable String note;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private CertificationPathChangeStatus status;

	@Column(name = "proposed_by_staff_id", nullable = false, updatable = false)
	private UUID proposedByStaffId;

	@Column(name = "proposed_at", nullable = false, updatable = false)
	private Instant proposedAt;

	@Column(name = "decided_by_staff_id")
	private @Nullable UUID decidedByStaffId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "rejection_reason")
	private @Nullable String rejectionReason;

	@Column(name = "applied_path_version")
	private @Nullable Integer appliedPathVersion;

	protected CertificationPathChangeEntity() {
		this.skillCode = "";
		this.levels = "[]";
		this.status = CertificationPathChangeStatus.PENDING_APPROVAL;
		this.proposedByStaffId = new UUID(0, 0);
		this.proposedAt = Instant.EPOCH;
	}

	/** A change awaiting approval. */
	public CertificationPathChangeEntity(String skillCode, int basedOnPathVersion, String levels,
			@Nullable String note, UUID proposedByStaffId, Instant proposedAt) {
		this.skillCode = Objects.requireNonNull(skillCode, "skillCode");
		this.basedOnPathVersion = basedOnPathVersion;
		this.levels = Objects.requireNonNull(levels, "levels");
		this.note = note;
		this.status = CertificationPathChangeStatus.PENDING_APPROVAL;
		this.proposedByStaffId = Objects.requireNonNull(proposedByStaffId, "proposedByStaffId");
		this.proposedAt = Objects.requireNonNull(proposedAt, "proposedAt");
	}

	/** Records the approval; the caller has applied the change as {@code appliedPathVersion}. */
	public void approved(UUID staffId, Instant at, int appliedPathVersion) {
		this.decidedByStaffId = Objects.requireNonNull(staffId, "staffId");
		this.decidedAt = Objects.requireNonNull(at, "at");
		this.appliedPathVersion = appliedPathVersion;
	}

	/** Records the rejection and its reason (kept here, never in the AuditLog). */
	public void rejected(UUID staffId, Instant at, String reason) {
		this.decidedByStaffId = Objects.requireNonNull(staffId, "staffId");
		this.decidedAt = Objects.requireNonNull(at, "at");
		this.rejectionReason = Objects.requireNonNull(reason, "reason");
	}

	/** Only through the change lifecycle's table. */
	public void changeStatus(CertificationPathChangeStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getSkillCode() {
		return skillCode;
	}

	public int getBasedOnPathVersion() {
		return basedOnPathVersion;
	}

	public String getLevels() {
		return levels;
	}

	public @Nullable String getNote() {
		return note;
	}

	public CertificationPathChangeStatus getStatus() {
		return status;
	}

	public UUID getProposedByStaffId() {
		return proposedByStaffId;
	}

	public Instant getProposedAt() {
		return proposedAt;
	}

	public @Nullable UUID getDecidedByStaffId() {
		return decidedByStaffId;
	}

	public @Nullable Instant getDecidedAt() {
		return decidedAt;
	}

	public @Nullable String getRejectionReason() {
		return rejectionReason;
	}

	public @Nullable Integer getAppliedPathVersion() {
		return appliedPathVersion;
	}

}
