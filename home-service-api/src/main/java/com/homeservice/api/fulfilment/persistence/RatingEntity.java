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

import com.homeservice.api.fulfilment.RatingModerationReason;
import com.homeservice.api.fulfilment.RatingVisibility;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The recipient customer's rating of a visit (table {@code fulfilment_ratings}), never edited: only
 * its visibility changes, through the rating transition table. The feedback and the moderation note
 * are free text: never logged, and no {@code toString} shows them. The aspect scores and the
 * providers it counts for are {@link RatingQueries}'.
 */
@Entity
@Table(name = "fulfilment_ratings")
public class RatingEntity extends MarketScopedEntity {

	@Column(name = "visit_id", nullable = false, updatable = false)
	private UUID visitId;

	@Column(name = "occurrence_id", nullable = false, updatable = false)
	private UUID occurrenceId;

	@Column(name = "customer_id", nullable = false, updatable = false)
	private UUID customerId;

	@Column(name = "overall", nullable = false, updatable = false)
	private short overall;

	@Column(name = "feedback", length = 1000)
	private @Nullable String feedback;

	@Column(name = "submitted_at", nullable = false, updatable = false)
	private Instant submittedAt;

	@Column(name = "visit_completed_at", nullable = false, updatable = false)
	private Instant visitCompletedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "visibility", nullable = false, length = 16)
	private RatingVisibility visibility;

	@Column(name = "moderated_by_staff_id")
	private @Nullable UUID moderatedByStaffId;

	@Column(name = "moderated_at")
	private @Nullable Instant moderatedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "moderation_reason", length = 32)
	private @Nullable RatingModerationReason moderationReason;

	@Column(name = "moderation_note", length = 500)
	private @Nullable String moderationNote;

	/** For JPA. */
	protected RatingEntity() {
		this.visitId = new UUID(0, 0);
		this.occurrenceId = new UUID(0, 0);
		this.customerId = new UUID(0, 0);
		this.submittedAt = Instant.EPOCH;
		this.visitCompletedAt = Instant.EPOCH;
		this.visibility = RatingVisibility.VISIBLE;
	}

	/** A VISIBLE rating. */
	public RatingEntity(UUID visitId, UUID occurrenceId, UUID customerId, int overall, @Nullable String feedback,
			Instant submittedAt, Instant visitCompletedAt) {
		if (overall < 1 || overall > 5) {
			throw new IllegalArgumentException("overall out of range");
		}
		this.visitId = Objects.requireNonNull(visitId, "visitId");
		this.occurrenceId = Objects.requireNonNull(occurrenceId, "occurrenceId");
		this.customerId = Objects.requireNonNull(customerId, "customerId");
		this.overall = (short) overall;
		this.feedback = feedback;
		this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt");
		this.visitCompletedAt = Objects.requireNonNull(visitCompletedAt, "visitCompletedAt");
		this.visibility = RatingVisibility.VISIBLE;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getVisitId() {
		return this.visitId;
	}

	public UUID getOccurrenceId() {
		return this.occurrenceId;
	}

	public UUID getCustomerId() {
		return this.customerId;
	}

	public int getOverall() {
		return this.overall;
	}

	public @Nullable String getFeedback() {
		return this.feedback;
	}

	public Instant getSubmittedAt() {
		return this.submittedAt;
	}

	public Instant getVisitCompletedAt() {
		return this.visitCompletedAt;
	}

	public RatingVisibility getVisibility() {
		return this.visibility;
	}

	public @Nullable UUID getModeratedByStaffId() {
		return this.moderatedByStaffId;
	}

	public @Nullable Instant getModeratedAt() {
		return this.moderatedAt;
	}

	public @Nullable RatingModerationReason getModerationReason() {
		return this.moderationReason;
	}

	public @Nullable String getModerationNote() {
		return this.moderationNote;
	}

	/** Stores a moderation: the visibility the transition table gave, by whom, why. */
	public void moderate(RatingVisibility visibility, UUID staffUserId, RatingModerationReason reason,
			@Nullable String note, Instant at) {
		this.visibility = Objects.requireNonNull(visibility, "visibility");
		this.moderatedByStaffId = Objects.requireNonNull(staffUserId, "staffUserId");
		this.moderationReason = Objects.requireNonNull(reason, "reason");
		this.moderationNote = note;
		this.moderatedAt = Objects.requireNonNull(at, "at");
	}

	@Override
	public String toString() {
		return "RatingEntity[id=" + getId() + ", <hidden>]";
	}

}
