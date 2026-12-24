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

import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.provider.StageOutcome;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The latest outcome of one pipeline stage of a provider; earlier outcomes are in its status
 * history. The note is internal free text, never logged.
 */
@Entity
@Table(name = "provider_stage_records")
public class StageRecordEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Enumerated(EnumType.STRING)
	@Column(name = "stage", nullable = false, updatable = false)
	private PipelineStage stage;

	@Enumerated(EnumType.STRING)
	@Column(name = "outcome", nullable = false)
	private StageOutcome outcome;

	@Enumerated(EnumType.STRING)
	@Column(name = "recorded_by_type", nullable = false)
	private ProviderActor.@Nullable Type recordedByType;

	@Column(name = "recorded_by_staff_id")
	private @Nullable UUID recordedByStaffId;

	@Column(name = "recorded_at", nullable = false)
	private Instant recordedAt;

	@Column(name = "document_id")
	private @Nullable UUID documentId;

	@Column(name = "valid_until")
	private @Nullable LocalDate validUntil;

	@Column(name = "note")
	private @Nullable String note;

	protected StageRecordEntity() {
		this.providerId = new UUID(0, 0);
		this.stage = PipelineStage.APPLICATION;
		this.outcome = StageOutcome.PASSED;
		this.recordedAt = Instant.EPOCH;
	}

	public StageRecordEntity(UUID providerId, PipelineStage stage, StageOutcome outcome, ProviderActor recordedBy,
			Instant recordedAt, @Nullable UUID documentId, @Nullable LocalDate validUntil, @Nullable String note) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.stage = Objects.requireNonNull(stage, "stage");
		this.outcome = outcome;
		this.recordedAt = recordedAt;
		record(outcome, recordedBy, recordedAt, documentId, validUntil, note);
	}

	/** Replaces the latest outcome (a retake, correction or re-verification). */
	public void record(StageOutcome outcome, ProviderActor recordedBy, Instant recordedAt, @Nullable UUID documentId,
			@Nullable LocalDate validUntil, @Nullable String note) {
		if (validUntil != null && outcome != StageOutcome.PASSED) {
			throw new IllegalArgumentException("Only a PASSED outcome has a validUntil");
		}
		this.outcome = Objects.requireNonNull(outcome, "outcome");
		this.recordedByType = recordedBy.type();
		this.recordedByStaffId = recordedBy.staffId();
		this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
		this.documentId = documentId;
		this.validUntil = validUntil;
		this.note = note;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public PipelineStage getStage() {
		return stage;
	}

	public StageOutcome getOutcome() {
		return outcome;
	}

	public ProviderActor getRecordedBy() {
		return ActorColumns.of(recordedByType, recordedByStaffId);
	}

	public Instant getRecordedAt() {
		return recordedAt;
	}

	public @Nullable UUID getDocumentId() {
		return documentId;
	}

	public @Nullable LocalDate getValidUntil() {
		return validUntil;
	}

	public @Nullable String getNote() {
		return note;
	}

}
