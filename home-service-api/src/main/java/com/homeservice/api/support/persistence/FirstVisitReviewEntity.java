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
 * A first-visit review of a provider's visit to a household (support.yaml AdminFirstVisitReview).
 * IDs, codes and times only; its staff notes are {@link SafeguardingStaffNoteEntity} rows. Its status
 * changes only through the support module's transition table, with named mutators.
 */
@Entity
@Table(name = "first_visit_reviews")
public class FirstVisitReviewEntity extends MarketScopedEntity {

	@Column(name = "assignment_id", nullable = false, updatable = false)
	private UUID assignmentId;

	@Column(name = "occurrence_id", nullable = false, updatable = false)
	private UUID occurrenceId;

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "customer_id", nullable = false, updatable = false)
	private UUID customerId;

	@Column(name = "service_code", nullable = false, updatable = false)
	private String serviceCode;

	@Column(name = "category_code", nullable = false, updatable = false)
	private String categoryCode;

	@Column(name = "visit_number", nullable = false, updatable = false)
	private int visitNumber;

	@Column(name = "visit_starts_at", nullable = false, updatable = false)
	private Instant visitStartsAt;

	@Column(name = "visit_ends_at", nullable = false, updatable = false)
	private Instant visitEndsAt;

	@Column(name = "due_by", nullable = false, updatable = false)
	private Instant dueBy;

	@Column(name = "blocks_from", nullable = false, updatable = false)
	private Instant blocksFrom;

	@Column(name = "status", nullable = false)
	private String status;

	@Column(name = "method")
	private @Nullable String method;

	@Column(name = "result")
	private @Nullable String result;

	@Column(name = "performed_at")
	private @Nullable Instant performedAt;

	@Column(name = "performed_by")
	private @Nullable UUID performedBy;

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

	@Column(name = "cancelled_at")
	private @Nullable Instant cancelledAt;

	protected FirstVisitReviewEntity() {
	}

	/** A new review; the market comes from the scope. */
	public FirstVisitReviewEntity(UUID assignmentId, UUID occurrenceId, UUID providerId, UUID customerId,
			String serviceCode, String categoryCode, int visitNumber, Instant visitStartsAt, Instant visitEndsAt,
			Instant dueBy, Instant blocksFrom, String status) {
		this.assignmentId = assignmentId;
		this.occurrenceId = occurrenceId;
		this.providerId = providerId;
		this.customerId = customerId;
		this.serviceCode = serviceCode;
		this.categoryCode = categoryCode;
		this.visitNumber = visitNumber;
		this.visitStartsAt = visitStartsAt;
		this.visitEndsAt = visitEndsAt;
		this.dueBy = dueBy;
		this.blocksFrom = blocksFrom;
		this.status = status;
	}

	public UUID id() {
		return Objects.requireNonNull(getId());
	}

	/** The status the transition table gave it (FirstVisitReviewLifecycle). */
	public void moveTo(String status) {
		this.status = status;
	}

	/** The supervisor's latest finding. */
	public void recordFinding(String method, String result, Instant performedAt, UUID performedBy, UUID recordedBy,
			Instant recordedAt) {
		this.method = method;
		this.result = result;
		this.performedAt = performedAt;
		this.performedBy = performedBy;
		this.recordedBy = recordedBy;
		this.recordedAt = recordedAt;
		// A finding done again after a RETURN waits for a new decision: the returned one is in the history.
		this.decision = null;
		this.decidedBy = null;
		this.decidedAt = null;
	}

	/** The officer's latest decision. */
	public void decide(String decision, UUID decidedBy, Instant decidedAt) {
		this.decision = decision;
		this.decidedBy = decidedBy;
		this.decidedAt = decidedAt;
	}

	public void cancel(String reason, Instant cancelledAt) {
		this.cancellationReason = reason;
		this.cancelledAt = cancelledAt;
	}

	public UUID getAssignmentId() {
		return assignmentId;
	}

	public UUID getOccurrenceId() {
		return occurrenceId;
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

	public int getVisitNumber() {
		return visitNumber;
	}

	public Instant getVisitStartsAt() {
		return visitStartsAt;
	}

	public Instant getVisitEndsAt() {
		return visitEndsAt;
	}

	public Instant getDueBy() {
		return dueBy;
	}

	public Instant getBlocksFrom() {
		return blocksFrom;
	}

	public String getStatus() {
		return status;
	}

	public @Nullable String getMethod() {
		return method;
	}

	public @Nullable String getResult() {
		return result;
	}

	public @Nullable Instant getPerformedAt() {
		return performedAt;
	}

	public @Nullable UUID getPerformedBy() {
		return performedBy;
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

	public @Nullable Instant getCancelledAt() {
		return cancelledAt;
	}

}
