package com.homeservice.api.training.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.training.PracticalSignOffStatus;
import com.homeservice.api.training.SignOffOutcome;

/**
 * A practical assessment of a provider for a module, recorded by its trainer (training.yaml
 * "PRACTICAL SIGN-OFF"). Never changed, except to be voided. The note and the void reason are free
 * text for staff: {@link #toString} leaves them out.
 */
@Entity
@Table(name = "training_practical_sign_offs")
public class PracticalSignOffEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "module_id", nullable = false, updatable = false)
	private UUID moduleId;

	@Column(name = "module_version", nullable = false, updatable = false)
	private int moduleVersion;

	@Enumerated(EnumType.STRING)
	@Column(name = "outcome", nullable = false, updatable = false)
	private SignOffOutcome outcome;

	@Column(name = "assessed_on", nullable = false, updatable = false)
	private LocalDate assessedOn;

	@Column(name = "note", updatable = false)
	private @Nullable String note;

	@Column(name = "trainer_staff_id", nullable = false, updatable = false)
	private UUID trainerStaffId;

	@Column(name = "recorded_at", nullable = false, updatable = false)
	private Instant recordedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private PracticalSignOffStatus status;

	@Column(name = "voided_at")
	private @Nullable Instant voidedAt;

	@Column(name = "voided_by_staff_id")
	private @Nullable UUID voidedByStaffId;

	@Column(name = "void_reason")
	private @Nullable String voidReason;

	protected PracticalSignOffEntity() {
		this.providerId = new UUID(0, 0);
		this.moduleId = new UUID(0, 0);
		this.outcome = SignOffOutcome.NOT_YET_COMPETENT;
		this.assessedOn = LocalDate.EPOCH;
		this.trainerStaffId = new UUID(0, 0);
		this.recordedAt = Instant.EPOCH;
		this.status = PracticalSignOffStatus.RECORDED;
	}

	public PracticalSignOffEntity(UUID providerId, UUID moduleId, int moduleVersion, SignOffOutcome outcome,
			LocalDate assessedOn, @Nullable String note, UUID trainerStaffId, Instant recordedAt) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.moduleId = Objects.requireNonNull(moduleId, "moduleId");
		this.moduleVersion = moduleVersion;
		this.outcome = Objects.requireNonNull(outcome, "outcome");
		this.assessedOn = Objects.requireNonNull(assessedOn, "assessedOn");
		this.note = note;
		this.trainerStaffId = Objects.requireNonNull(trainerStaffId, "trainerStaffId");
		this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
		this.status = PracticalSignOffStatus.RECORDED;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/**
	 * Records who voided the sign-off, when and why. The status changes separately, through the
	 * transition table.
	 */
	public void voided(Instant at, UUID staffId, String reason) {
		this.voidedAt = Objects.requireNonNull(at, "at");
		this.voidedByStaffId = Objects.requireNonNull(staffId, "staffId");
		this.voidReason = Objects.requireNonNull(reason, "reason");
	}

	/** Stores a status the sign-off's transition table returned. */
	public void changeStatus(PracticalSignOffStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** Whether this is a RECORDED, COMPETENT sign-off: one a completion can rest on. */
	public boolean isRecordedCompetent() {
		return this.status == PracticalSignOffStatus.RECORDED && this.outcome == SignOffOutcome.COMPETENT;
	}

	public UUID getProviderId() {
		return providerId;
	}

	public UUID getModuleId() {
		return moduleId;
	}

	public int getModuleVersion() {
		return moduleVersion;
	}

	public SignOffOutcome getOutcome() {
		return outcome;
	}

	public LocalDate getAssessedOn() {
		return assessedOn;
	}

	public @Nullable String getNote() {
		return note;
	}

	public UUID getTrainerStaffId() {
		return trainerStaffId;
	}

	public Instant getRecordedAt() {
		return recordedAt;
	}

	public PracticalSignOffStatus getStatus() {
		return status;
	}

	public @Nullable Instant getVoidedAt() {
		return voidedAt;
	}

	public @Nullable UUID getVoidedByStaffId() {
		return voidedByStaffId;
	}

	public @Nullable String getVoidReason() {
		return voidReason;
	}

	@Override
	public String toString() {
		return "PracticalSignOffEntity[id=" + getId() + ", status=" + this.status + "]";
	}

}
