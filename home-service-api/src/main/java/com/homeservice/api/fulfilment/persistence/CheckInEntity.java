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

import com.homeservice.api.fulfilment.CheckInMethod;
import com.homeservice.api.fulfilment.CheckInVerification;
import com.homeservice.api.fulfilment.GpsFallbackReason;
import com.homeservice.api.fulfilment.StaffConfirmationChannel;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A visit's accepted check-in (table {@code fulfilment_check_ins}), at most one per visit. Made with
 * the factory method of its method, so the method's columns always match. Its verification changes
 * only through the check-in verification transition table.
 */
@Entity
@Table(name = "fulfilment_check_ins")
public class CheckInEntity extends MarketScopedEntity {

	@Column(name = "visit_id", nullable = false, updatable = false)
	private UUID visitId;

	@Enumerated(EnumType.STRING)
	@Column(name = "method", nullable = false, length = 16, updatable = false)
	private CheckInMethod method;

	@Enumerated(EnumType.STRING)
	@Column(name = "verification", nullable = false, length = 32)
	private CheckInVerification verification;

	@Column(name = "checked_in_at", nullable = false, updatable = false)
	private Instant checkedInAt;

	@Column(name = "recorded_at", updatable = false)
	private @Nullable Instant recordedAt;

	@Column(name = "late", nullable = false, updatable = false)
	private boolean late;

	@Column(name = "provider_id", updatable = false)
	private @Nullable UUID providerId;

	@Column(name = "recorded_by_staff_id", updatable = false)
	private @Nullable UUID recordedByStaffId;

	@Enumerated(EnumType.STRING)
	@Column(name = "confirmed_through", length = 32, updatable = false)
	private @Nullable StaffConfirmationChannel confirmedThrough;

	@Column(name = "gps_fix_id", updatable = false)
	private @Nullable UUID gpsFixId;

	@Enumerated(EnumType.STRING)
	@Column(name = "gps_reason", length = 32, updatable = false)
	private @Nullable GpsFallbackReason gpsReason;

	@Column(name = "decided_by_staff_id")
	private @Nullable UUID decidedByStaffId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "note", length = 500)
	private @Nullable String note;

	/** For JPA. */
	protected CheckInEntity() {
		this.visitId = new UUID(0, 0);
		this.method = CheckInMethod.CODE;
		this.verification = CheckInVerification.VERIFIED;
		this.checkedInAt = Instant.EPOCH;
	}

	private CheckInEntity(UUID visitId, CheckInMethod method, CheckInVerification verification, Instant checkedInAt,
			@Nullable Instant recordedAt, boolean late) {
		this.visitId = Objects.requireNonNull(visitId, "visitId");
		this.method = method;
		this.verification = verification;
		this.checkedInAt = Objects.requireNonNull(checkedInAt, "checkedInAt");
		this.recordedAt = recordedAt;
		this.late = late;
	}

	/** A check-in with the customer's code or QR value: VERIFIED. */
	public static CheckInEntity byCode(UUID visitId, CheckInMethod method, UUID providerId, Instant checkedInAt,
			@Nullable Instant recordedAt, boolean late) {
		if (method != CheckInMethod.CODE && method != CheckInMethod.QR) {
			throw new IllegalArgumentException("A code check-in is by CODE or QR");
		}
		CheckInEntity checkIn = new CheckInEntity(visitId, method, CheckInVerification.VERIFIED, checkedInAt,
				recordedAt, late);
		checkIn.providerId = Objects.requireNonNull(providerId, "providerId");
		return checkIn;
	}

	/** A GPS check-in: PENDING_VERIFICATION until operations decide. */
	public static CheckInEntity byGps(UUID visitId, UUID providerId, UUID gpsFixId, GpsFallbackReason reason,
			Instant checkedInAt, @Nullable Instant recordedAt, boolean late) {
		CheckInEntity checkIn = new CheckInEntity(visitId, CheckInMethod.GPS, CheckInVerification.PENDING_VERIFICATION,
				checkedInAt, recordedAt, late);
		checkIn.providerId = Objects.requireNonNull(providerId, "providerId");
		checkIn.gpsFixId = Objects.requireNonNull(gpsFixId, "gpsFixId");
		checkIn.gpsReason = Objects.requireNonNull(reason, "reason");
		return checkIn;
	}

	/** A check-in staff recorded after operations confirmed the arrival: VERIFIED. */
	public static CheckInEntity byOperations(UUID visitId, UUID staffUserId, StaffConfirmationChannel channel,
			Instant arrivedAt, boolean late, String note) {
		CheckInEntity checkIn = new CheckInEntity(visitId, CheckInMethod.OPERATIONS, CheckInVerification.VERIFIED,
				arrivedAt, null, late);
		checkIn.recordedByStaffId = Objects.requireNonNull(staffUserId, "staffUserId");
		checkIn.confirmedThrough = Objects.requireNonNull(channel, "channel");
		checkIn.note = Objects.requireNonNull(note, "note");
		return checkIn;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getVisitId() {
		return this.visitId;
	}

	public CheckInMethod getMethod() {
		return this.method;
	}

	public CheckInVerification getVerification() {
		return this.verification;
	}

	public Instant getCheckedInAt() {
		return this.checkedInAt;
	}

	public @Nullable Instant getRecordedAt() {
		return this.recordedAt;
	}

	public boolean isLate() {
		return this.late;
	}

	public @Nullable UUID getProviderId() {
		return this.providerId;
	}

	public @Nullable UUID getRecordedByStaffId() {
		return this.recordedByStaffId;
	}

	public @Nullable StaffConfirmationChannel getConfirmedThrough() {
		return this.confirmedThrough;
	}

	public @Nullable UUID getGpsFixId() {
		return this.gpsFixId;
	}

	public @Nullable GpsFallbackReason getGpsReason() {
		return this.gpsReason;
	}

	public @Nullable UUID getDecidedByStaffId() {
		return this.decidedByStaffId;
	}

	public @Nullable Instant getDecidedAt() {
		return this.decidedAt;
	}

	public @Nullable String getNote() {
		return this.note;
	}

	/** Stores operations' decision, the new verification the transition table gave. */
	public void decide(CheckInVerification verification, UUID staffUserId, Instant at, String note) {
		this.verification = Objects.requireNonNull(verification, "verification");
		this.decidedByStaffId = Objects.requireNonNull(staffUserId, "staffUserId");
		this.decidedAt = Objects.requireNonNull(at, "at");
		this.note = Objects.requireNonNull(note, "note");
	}

}
