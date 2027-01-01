package com.homeservice.api.fulfilment.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A visit record (table {@code fulfilment_visits}): one per occurrence, created when the occurrence
 * first becomes PROVIDER_CONFIRMED. The occurrence's status is scheduling's and never copied here.
 * The code seed is a secret ({@code CheckInCodes}): never logged, and {@link #toString} leaves it out.
 */
@Entity
@Table(name = "fulfilment_visits")
public class VisitEntity extends MarketScopedEntity {

	@Column(name = "occurrence_id", nullable = false, updatable = false)
	private UUID occurrenceId;

	@Column(name = "agreement_id", nullable = false, updatable = false)
	private UUID agreementId;

	@Column(name = "code_seed", nullable = false, updatable = false)
	private byte[] codeSeed;

	@Column(name = "wrong_code_attempts", nullable = false)
	private int wrongCodeAttempts;

	@Column(name = "code_locked_until")
	private @Nullable Instant codeLockedUntil;

	@Column(name = "code_disabled", nullable = false)
	private boolean codeDisabled;

	@Column(name = "departed_at")
	private @Nullable Instant departedAt;

	@Column(name = "departed_recorded_at")
	private @Nullable Instant departedRecordedAt;

	@Column(name = "departed_by_staff_id")
	private @Nullable UUID departedByStaffId;

	@Column(name = "started_at")
	private @Nullable Instant startedAt;

	@Column(name = "started_recorded_at")
	private @Nullable Instant startedRecordedAt;

	@Column(name = "started_by_staff_id")
	private @Nullable UUID startedByStaffId;

	@Column(name = "completed_at")
	private @Nullable Instant completedAt;

	@Column(name = "completed_recorded_at")
	private @Nullable Instant completedRecordedAt;

	@Column(name = "completed_by_staff_id")
	private @Nullable UUID completedByStaffId;

	@Column(name = "note_for_customer", length = 500)
	private @Nullable String noteForCustomer;

	@Column(name = "customer_confirmed_at")
	private @Nullable Instant customerConfirmedAt;

	/** For JPA. */
	protected VisitEntity() {
		this.occurrenceId = new UUID(0, 0);
		this.agreementId = new UUID(0, 0);
		this.codeSeed = new byte[0];
	}

	public VisitEntity(UUID occurrenceId, UUID agreementId, byte[] codeSeed) {
		this.occurrenceId = Objects.requireNonNull(occurrenceId, "occurrenceId");
		this.agreementId = Objects.requireNonNull(agreementId, "agreementId");
		this.codeSeed = codeSeed.clone();
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	public UUID getAgreementId() {
		return this.agreementId;
	}

	/** The secret seed of the check-in code; never log it. */
	public byte[] codeSeed() {
		return this.codeSeed.clone();
	}

	public int getWrongCodeAttempts() {
		return this.wrongCodeAttempts;
	}

	public @Nullable Instant getCodeLockedUntil() {
		return this.codeLockedUntil;
	}

	public boolean isCodeDisabled() {
		return this.codeDisabled;
	}

	public @Nullable Instant getDepartedAt() {
		return this.departedAt;
	}

	public @Nullable Instant getDepartedRecordedAt() {
		return this.departedRecordedAt;
	}

	public @Nullable UUID getDepartedByStaffId() {
		return this.departedByStaffId;
	}

	public @Nullable Instant getStartedAt() {
		return this.startedAt;
	}

	public @Nullable Instant getStartedRecordedAt() {
		return this.startedRecordedAt;
	}

	public @Nullable UUID getStartedByStaffId() {
		return this.startedByStaffId;
	}

	public @Nullable Instant getCompletedAt() {
		return this.completedAt;
	}

	public @Nullable Instant getCompletedRecordedAt() {
		return this.completedRecordedAt;
	}

	public @Nullable UUID getCompletedByStaffId() {
		return this.completedByStaffId;
	}

	public @Nullable String getNoteForCustomer() {
		return this.noteForCustomer;
	}

	/** One more wrong code or QR attempt. */
	public void countWrongAttempt() {
		this.wrongCodeAttempts++;
	}

	/** Locks code and QR check-in until then. */
	public void lockCodeUntil(Instant until) {
		this.codeLockedUntil = Objects.requireNonNull(until, "until");
	}

	/** Disables code and QR check-in for good (the visit's total cap). */
	public void disableCode() {
		this.codeDisabled = true;
	}

	public void depart(Instant at, @Nullable Instant recordedAt, @Nullable UUID staffId) {
		this.departedAt = Objects.requireNonNull(at, "at");
		this.departedRecordedAt = recordedAt;
		this.departedByStaffId = staffId;
	}

	/** A departure undone by staff: the visit is waiting for its provider again. */
	public void undoDeparture() {
		this.departedAt = null;
		this.departedRecordedAt = null;
		this.departedByStaffId = null;
	}

	public void start(Instant at, @Nullable Instant recordedAt, @Nullable UUID staffId) {
		this.startedAt = Objects.requireNonNull(at, "at");
		this.startedRecordedAt = recordedAt;
		this.startedByStaffId = staffId;
	}

	public void complete(Instant at, @Nullable Instant recordedAt, @Nullable UUID staffId,
			@Nullable String noteForCustomer) {
		this.completedAt = Objects.requireNonNull(at, "at");
		this.completedRecordedAt = recordedAt;
		this.completedByStaffId = staffId;
		this.noteForCustomer = noteForCustomer;
	}

	public @Nullable Instant getCustomerConfirmedAt() {
		return this.customerConfirmedAt;
	}

	/** Records the recipient's completion confirmation, once (Q10); it changes no status. */
	public void confirmByCustomer(Instant at) {
		if (this.customerConfirmedAt == null) {
			this.customerConfirmedAt = Objects.requireNonNull(at, "at");
		}
	}

	@Override
	public String toString() {
		return "VisitEntity[id=" + getId() + ", occurrenceId=" + this.occurrenceId + "]";
	}

}
