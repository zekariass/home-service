package com.homeservice.api.support.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A meet-and-greet of a provider with a household (support.yaml AdminMeetAndGreet). IDs, codes and
 * times only; its staff notes are {@link SafeguardingStaffNoteEntity} rows. Its status changes only
 * through the support module's transition table, with named mutators.
 */
@Entity
@Table(name = "meet_and_greets")
public class MeetAndGreetEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "customer_id", nullable = false, updatable = false)
	private UUID customerId;

	@Column(name = "service_code", nullable = false, updatable = false)
	private String serviceCode;

	@Column(name = "category_code", nullable = false, updatable = false)
	private String categoryCode;

	@Column(name = "request_id", updatable = false)
	private @Nullable UUID requestId;

	@Column(name = "agreement_id", updatable = false)
	private @Nullable UUID agreementId;

	@Column(name = "for_placement", nullable = false, updatable = false)
	private boolean forPlacement;

	@Column(name = "status", nullable = false)
	private String status;

	@Column(name = "mode", nullable = false)
	private String mode;

	@Column(name = "scheduled_start", nullable = false)
	private Instant scheduledStart;

	@Column(name = "scheduled_end", nullable = false)
	private Instant scheduledEnd;

	@Column(name = "scheduled_by", nullable = false, updatable = false)
	private UUID scheduledBy;

	@Column(name = "scheduled_at", nullable = false, updatable = false)
	private Instant scheduledAt;

	@Column(name = "idempotency_key", nullable = false, updatable = false)
	private String idempotencyKey;

	@Column(name = "request_fingerprint", nullable = false, updatable = false)
	private String requestFingerprint;

	@Column(name = "result")
	private @Nullable String result;

	@Column(name = "held_at")
	private @Nullable Instant heldAt;

	@Column(name = "conducted_by")
	private @Nullable UUID conductedBy;

	@Column(name = "recorded_by")
	private @Nullable UUID recordedBy;

	@Column(name = "recorded_at")
	private @Nullable Instant recordedAt;

	@Column(name = "decision")
	private @Nullable String decision;

	@Column(name = "decided_by")
	private @Nullable UUID decidedBy;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

	@Column(name = "cancellation_reason")
	private @Nullable String cancellationReason;

	@Column(name = "cancelled_by")
	private @Nullable UUID cancelledBy;

	@Column(name = "cancelled_at")
	private @Nullable Instant cancelledAt;

	@Column(name = "revocation_reason")
	private @Nullable String revocationReason;

	@Column(name = "revoked_by")
	private @Nullable UUID revokedBy;

	@Column(name = "revoked_at")
	private @Nullable Instant revokedAt;

	protected MeetAndGreetEntity() {
	}

	/** A new SCHEDULED meet-and-greet; the market comes from the scope. */
	public MeetAndGreetEntity(UUID providerId, UUID customerId, String serviceCode, String categoryCode,
			@Nullable UUID requestId, @Nullable UUID agreementId, boolean forPlacement, String status, String mode,
			Instant scheduledStart, Instant scheduledEnd, UUID scheduledBy, Instant scheduledAt, String idempotencyKey,
			String requestFingerprint) {
		this.providerId = providerId;
		this.customerId = customerId;
		this.serviceCode = serviceCode;
		this.categoryCode = categoryCode;
		this.requestId = requestId;
		this.agreementId = agreementId;
		this.forPlacement = forPlacement;
		this.status = status;
		this.mode = mode;
		this.scheduledStart = scheduledStart;
		this.scheduledEnd = scheduledEnd;
		this.scheduledBy = scheduledBy;
		this.scheduledAt = scheduledAt;
		this.idempotencyKey = idempotencyKey;
		this.requestFingerprint = requestFingerprint;
	}

	public UUID id() {
		return Objects.requireNonNull(getId());
	}

	/** SCHEDULED to SCHEDULED at another time or in another mode. */
	public void reschedule(String mode, Instant scheduledStart, Instant scheduledEnd) {
		this.mode = mode;
		this.scheduledStart = scheduledStart;
		this.scheduledEnd = scheduledEnd;
	}

	/** The outcome, and the status the transition table gave it. */
	public void recordOutcome(String status, String result, Instant heldAt, String mode, UUID conductedBy,
			UUID recordedBy, Instant recordedAt) {
		this.status = status;
		this.result = result;
		this.heldAt = heldAt;
		this.mode = mode;
		this.conductedBy = conductedBy;
		this.recordedBy = recordedBy;
		this.recordedAt = recordedAt;
	}

	/** The officer's decision, and the status the transition table gave it. */
	public void decide(String status, String decision, UUID decidedBy, Instant decidedAt) {
		this.status = status;
		this.decision = decision;
		this.decidedBy = decidedBy;
		this.decidedAt = decidedAt;
	}

	public void cancel(String status, String reason, UUID cancelledBy, Instant cancelledAt) {
		this.status = status;
		this.cancellationReason = reason;
		this.cancelledBy = cancelledBy;
		this.cancelledAt = cancelledAt;
	}

	public void revoke(String status, String reason, UUID revokedBy, Instant revokedAt) {
		this.status = status;
		this.revocationReason = reason;
		this.revokedBy = revokedBy;
		this.revokedAt = revokedAt;
	}

	public UUID getProviderId() {
		return providerId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public String getServiceCode() {
		return serviceCode;
	}

	public String getCategoryCode() {
		return categoryCode;
	}

	public @Nullable UUID getRequestId() {
		return requestId;
	}

	public @Nullable UUID getAgreementId() {
		return agreementId;
	}

	public boolean isForPlacement() {
		return forPlacement;
	}

	public String getStatus() {
		return status;
	}

	public String getMode() {
		return mode;
	}

	public Instant getScheduledStart() {
		return scheduledStart;
	}

	public Instant getScheduledEnd() {
		return scheduledEnd;
	}

	public UUID getScheduledBy() {
		return scheduledBy;
	}

	public Instant getScheduledAt() {
		return scheduledAt;
	}

	public String getIdempotencyKey() {
		return idempotencyKey;
	}

	public String getRequestFingerprint() {
		return requestFingerprint;
	}

	public @Nullable String getResult() {
		return result;
	}

	public @Nullable Instant getHeldAt() {
		return heldAt;
	}

	public @Nullable UUID getConductedBy() {
		return conductedBy;
	}

	public @Nullable UUID getRecordedBy() {
		return recordedBy;
	}

	public @Nullable Instant getRecordedAt() {
		return recordedAt;
	}

	public @Nullable String getDecision() {
		return decision;
	}

	public @Nullable UUID getDecidedBy() {
		return decidedBy;
	}

	public @Nullable Instant getDecidedAt() {
		return decidedAt;
	}

	public @Nullable String getCancellationReason() {
		return cancellationReason;
	}

	public @Nullable UUID getCancelledBy() {
		return cancelledBy;
	}

	public @Nullable Instant getCancelledAt() {
		return cancelledAt;
	}

	public @Nullable String getRevocationReason() {
		return revocationReason;
	}

	public @Nullable UUID getRevokedBy() {
		return revokedBy;
	}

	public @Nullable Instant getRevokedAt() {
		return revokedAt;
	}

}
