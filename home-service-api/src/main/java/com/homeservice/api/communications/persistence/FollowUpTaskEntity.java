package com.homeservice.api.communications.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.communications.FollowUpTaskCreatorType;
import com.homeservice.api.communications.FollowUpTaskStatus;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A follow-up task on a record (communications.yaml FOLLOW-UP TASKS). Its status changes only
 * through the {@code FollowUpTaskLifecycle} table. Its {@link #toString} names no free text.
 */
@Entity
@Table(name = "follow_up_tasks")
public class FollowUpTaskEntity extends MarketScopedEntity {

	@Column(name = "record_type", nullable = false, updatable = false, length = 64)
	private @Nullable String recordType;

	@Column(name = "record_id", nullable = false, updatable = false)
	private @Nullable UUID recordId;

	@Column(name = "next_action", length = 200)
	private @Nullable String nextAction;

	@Column(name = "due_at", nullable = false, updatable = false)
	private @Nullable Instant dueAt;

	@Column(name = "owner_id", nullable = false)
	private @Nullable UUID ownerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, length = 20)
	private @Nullable FollowUpTaskStatus status;

	@Column(name = "source_contact_id", updatable = false)
	private @Nullable UUID sourceContactId;

	@Enumerated(EnumType.STRING)
	@Column(name = "created_by_type", nullable = false, updatable = false, length = 10)
	private @Nullable FollowUpTaskCreatorType createdByType;

	@Column(name = "created_by", updatable = false)
	private @Nullable UUID createdBy;

	@Column(name = "reassigned_at")
	private @Nullable Instant reassignedAt;

	@Column(name = "reassigned_by")
	private @Nullable UUID reassignedBy;

	@Column(name = "completed_at")
	private @Nullable Instant completedAt;

	@Column(name = "completed_by")
	private @Nullable UUID completedBy;

	@Column(name = "completion_note", length = 500)
	private @Nullable String completionNote;

	@Column(name = "idempotency_key", updatable = false, length = 64)
	private @Nullable String idempotencyKey;

	/** For JPA. */
	protected FollowUpTaskEntity() {
	}

	/**
	 * An OPEN task created by a staff user, with the contact it came with or the Idempotency-Key of
	 * its own request.
	 */
	public FollowUpTaskEntity(String recordType, UUID recordId, String nextAction, Instant dueAt, UUID ownerId,
			UUID createdBy, @Nullable UUID sourceContactId, @Nullable String idempotencyKey) {
		this.recordType = Objects.requireNonNull(recordType, "recordType");
		this.recordId = Objects.requireNonNull(recordId, "recordId");
		this.nextAction = Objects.requireNonNull(nextAction, "nextAction");
		this.dueAt = Objects.requireNonNull(dueAt, "dueAt");
		this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
		this.status = FollowUpTaskStatus.OPEN;
		this.createdByType = FollowUpTaskCreatorType.STAFF;
		this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
		this.sourceContactId = sourceContactId;
		this.idempotencyKey = idempotencyKey;
	}

	/** Stores the status the transition table gave, with who completed it and their optional note. */
	public void complete(FollowUpTaskStatus completed, UUID staffUserId, Instant at, @Nullable String note) {
		this.status = Objects.requireNonNull(completed, "completed");
		this.completedBy = Objects.requireNonNull(staffUserId, "staffUserId");
		this.completedAt = Objects.requireNonNull(at, "at");
		this.completionNote = note;
	}

	/** Gives the task to another owner; not a status change. */
	public void reassign(UUID newOwnerId, UUID staffUserId, Instant at) {
		this.ownerId = Objects.requireNonNull(newOwnerId, "newOwnerId");
		this.reassignedBy = Objects.requireNonNull(staffUserId, "staffUserId");
		this.reassignedAt = Objects.requireNonNull(at, "at");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getRecordType() {
		return Objects.requireNonNull(this.recordType, "recordType");
	}

	public UUID getRecordId() {
		return Objects.requireNonNull(this.recordId, "recordId");
	}

	public @Nullable String getNextAction() {
		return this.nextAction;
	}

	public Instant getDueAt() {
		return Objects.requireNonNull(this.dueAt, "dueAt");
	}

	public UUID getOwnerId() {
		return Objects.requireNonNull(this.ownerId, "ownerId");
	}

	public FollowUpTaskStatus getStatus() {
		return Objects.requireNonNull(this.status, "status");
	}

	public @Nullable UUID getSourceContactId() {
		return this.sourceContactId;
	}

	public FollowUpTaskCreatorType getCreatedByType() {
		return Objects.requireNonNull(this.createdByType, "createdByType");
	}

	public @Nullable UUID getCreatedBy() {
		return this.createdBy;
	}

	public @Nullable Instant getReassignedAt() {
		return this.reassignedAt;
	}

	public @Nullable UUID getReassignedBy() {
		return this.reassignedBy;
	}

	public @Nullable Instant getCompletedAt() {
		return this.completedAt;
	}

	public @Nullable UUID getCompletedBy() {
		return this.completedBy;
	}

	public @Nullable String getCompletionNote() {
		return this.completionNote;
	}

	@Override
	public String toString() {
		return "FollowUpTaskEntity[id=" + getId() + ", recordType=" + this.recordType + ", status=" + this.status + "]";
	}

}
