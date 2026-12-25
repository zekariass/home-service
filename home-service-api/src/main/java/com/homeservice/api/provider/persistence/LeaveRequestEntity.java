package com.homeservice.api.provider.persistence;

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

import com.homeservice.api.provider.LeaveRequestStatus;
import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A provider's leave request (provider.yaml LeaveRequestInput, Q13): whole local days, inclusive.
 * The note, the decision note and the message are free text, never logged; {@link #toString()}
 * shows only the ID. The status changes only through {@code LeaveLifecycle}.
 */
@Entity
@Table(name = "provider_leave_requests")
public class LeaveRequestEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "starts_on", nullable = false, updatable = false)
	private LocalDate startsOn;

	@Column(name = "ends_on", nullable = false, updatable = false)
	private LocalDate endsOn;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private LeaveRequestStatus status;

	@Column(name = "note", updatable = false)
	private @Nullable String note;

	@Enumerated(EnumType.STRING)
	@Column(name = "requested_by_type", nullable = false, updatable = false)
	private ProviderActor.@Nullable Type requestedByType;

	@Column(name = "requested_by_staff_id", updatable = false)
	private @Nullable UUID requestedByStaffId;

	@Column(name = "requested_at", nullable = false, updatable = false)
	private Instant requestedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "decided_by_type")
	private ProviderActor.@Nullable Type decidedByType;

	@Column(name = "decided_by_staff_id")
	private @Nullable UUID decidedByStaffId;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "decision_note")
	private @Nullable String decisionNote;

	@Column(name = "message_to_provider")
	private @Nullable String messageToProvider;

	protected LeaveRequestEntity() {
		this.providerId = new UUID(0, 0);
		this.startsOn = LocalDate.EPOCH;
		this.endsOn = LocalDate.EPOCH;
		this.status = LeaveRequestStatus.REQUESTED;
		this.requestedAt = Instant.EPOCH;
	}

	public LeaveRequestEntity(UUID providerId, LocalDate startsOn, LocalDate endsOn, @Nullable String note,
			ProviderActor requestedBy, Instant requestedAt) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.startsOn = Objects.requireNonNull(startsOn, "startsOn");
		this.endsOn = Objects.requireNonNull(endsOn, "endsOn");
		this.status = LeaveRequestStatus.REQUESTED;
		this.note = note;
		this.requestedByType = requestedBy.type();
		this.requestedByStaffId = requestedBy.staffId();
		this.requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/** Stores a status the transition table returned. */
	public void changeStatus(LeaveRequestStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	/** Records who decided (approved, declined or cancelled) and when, with the notes. */
	public void decide(ProviderActor by, Instant at, @Nullable String decisionNote,
			@Nullable String messageToProvider) {
		this.decidedByType = by.type();
		this.decidedByStaffId = by.staffId();
		this.decidedAt = Objects.requireNonNull(at, "at");
		// A cancellation without a note or message keeps the earlier decision's (an approval's).
		if (decisionNote != null) {
			this.decisionNote = decisionNote;
		}
		if (messageToProvider != null) {
			this.messageToProvider = messageToProvider;
		}
	}

	public UUID getProviderId() {
		return providerId;
	}

	public LocalDate getStartsOn() {
		return startsOn;
	}

	public LocalDate getEndsOn() {
		return endsOn;
	}

	public LeaveRequestStatus getStatus() {
		return status;
	}

	public @Nullable String getNote() {
		return note;
	}

	public ProviderActor getRequestedBy() {
		return ActorColumns.of(requestedByType, requestedByStaffId);
	}

	public Instant getRequestedAt() {
		return requestedAt;
	}

	public @Nullable ProviderActor getDecidedBy() {
		return ActorColumns.ofNullable(decidedByType, decidedByStaffId);
	}

	public @Nullable Instant getDecidedAt() {
		return decidedAt;
	}

	public @Nullable String getDecisionNote() {
		return decisionNote;
	}

	public @Nullable String getMessageToProvider() {
		return messageToProvider;
	}

	@Override
	public String toString() {
		return "LeaveRequestEntity[id=" + getId() + "]";
	}

}
