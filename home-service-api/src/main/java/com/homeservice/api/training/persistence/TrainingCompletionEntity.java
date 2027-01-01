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
import com.homeservice.api.training.TrainingCompletionStatus;

/**
 * A provider's completion of a module, recorded by the system, and the attempt and practical
 * sign-off it rests on.
 */
@Entity
@Table(name = "training_completions")
public class TrainingCompletionEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "module_id", nullable = false, updatable = false)
	private UUID moduleId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private TrainingCompletionStatus status;

	@Column(name = "attempt_id", updatable = false)
	private @Nullable UUID attemptId;

	@Column(name = "sign_off_id", updatable = false)
	private @Nullable UUID signOffId;

	@Column(name = "completed_at", nullable = false, updatable = false)
	private Instant completedAt;

	@Column(name = "withdrawn_at")
	private @Nullable Instant withdrawnAt;

	protected TrainingCompletionEntity() {
		this.providerId = new UUID(0, 0);
		this.moduleId = new UUID(0, 0);
		this.status = TrainingCompletionStatus.COMPLETED;
		this.completedAt = Instant.EPOCH;
	}

	public TrainingCompletionEntity(UUID providerId, UUID moduleId, @Nullable UUID attemptId, @Nullable UUID signOffId,
			Instant completedAt) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.moduleId = Objects.requireNonNull(moduleId, "moduleId");
		this.status = TrainingCompletionStatus.COMPLETED;
		if (attemptId == null && signOffId == null) {
			throw new IllegalArgumentException("A completion rests on an attempt, a sign-off or both");
		}
		this.attemptId = attemptId;
		this.signOffId = signOffId;
		this.completedAt = Objects.requireNonNull(completedAt, "completedAt");
	}

	/**
	 * Records when the completion was withdrawn. The status changes separately, through the
	 * transition table.
	 */
	public void withdrawn(Instant at) {
		this.withdrawnAt = Objects.requireNonNull(at, "at");
	}

	/** Stores a status the completion's transition table returned. */
	public void changeStatus(TrainingCompletionStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public UUID getModuleId() {
		return moduleId;
	}

	public TrainingCompletionStatus getStatus() {
		return status;
	}

	public @Nullable UUID getAttemptId() {
		return attemptId;
	}

	public @Nullable UUID getSignOffId() {
		return signOffId;
	}

	public Instant getCompletedAt() {
		return completedAt;
	}

	public @Nullable Instant getWithdrawnAt() {
		return withdrawnAt;
	}

}
