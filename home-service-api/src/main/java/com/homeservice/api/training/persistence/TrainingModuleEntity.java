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
import com.homeservice.api.training.TrainingModuleStatus;

/**
 * A training module of the market: its code, status, its draft's content (JSON, with answer keys)
 * and its current published version. Versions are {@link TrainingModuleVersionEntity} rows.
 * Change the status only through the module's transition table.
 */
@Entity
@Table(name = "training_modules")
public class TrainingModuleEntity extends MarketScopedEntity {

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private TrainingModuleStatus status;

	@Column(name = "draft_content", nullable = false)
	private String draftContent;

	@Column(name = "draft_changed", nullable = false)
	private boolean draftChanged;

	@Column(name = "current_version")
	private @Nullable Integer currentVersion;

	@Column(name = "published_at")
	private @Nullable Instant publishedAt;

	@Column(name = "retired_at")
	private @Nullable Instant retiredAt;

	@Column(name = "retired_by_type")
	private @Nullable String retiredByType;

	@Column(name = "retired_by_staff_id")
	private @Nullable UUID retiredByStaffId;

	@Column(name = "retirement_reason")
	private @Nullable String retirementReason;

	@Column(name = "created_by_staff_id", nullable = false, updatable = false)
	private UUID createdByStaffId;

	protected TrainingModuleEntity() {
		this.code = "";
		this.status = TrainingModuleStatus.DRAFT;
		this.draftContent = "";
		this.createdByStaffId = new UUID(0, 0);
	}

	public TrainingModuleEntity(String code, String draftContent, UUID createdByStaffId) {
		this.code = Objects.requireNonNull(code, "code");
		this.status = TrainingModuleStatus.DRAFT;
		this.draftContent = Objects.requireNonNull(draftContent, "draftContent");
		this.draftChanged = true;
		this.createdByStaffId = Objects.requireNonNull(createdByStaffId, "createdByStaffId");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	/** Replaces the draft; {@code changed} says whether it differs from the current version. */
	public void replaceDraft(String content, boolean changed) {
		this.draftContent = Objects.requireNonNull(content, "content");
		this.draftChanged = changed;
	}

	/** The draft was published as {@code version}; the draft stays, as a copy of it. */
	public void published(int version, Instant at) {
		this.currentVersion = version;
		this.publishedAt = Objects.requireNonNull(at, "at");
		this.draftChanged = false;
	}

	public void retired(Instant at, UUID staffId, String reason) {
		this.retiredAt = Objects.requireNonNull(at, "at");
		this.retiredByType = "STAFF";
		this.retiredByStaffId = Objects.requireNonNull(staffId, "staffId");
		this.retirementReason = Objects.requireNonNull(reason, "reason");
	}

	/** Stores a status the module's transition table returned. */
	public void changeStatus(TrainingModuleStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public String getCode() {
		return code;
	}

	public TrainingModuleStatus getStatus() {
		return status;
	}

	public String getDraftContent() {
		return draftContent;
	}

	public boolean isDraftChanged() {
		return draftChanged;
	}

	public @Nullable Integer getCurrentVersion() {
		return currentVersion;
	}

	public @Nullable Instant getPublishedAt() {
		return publishedAt;
	}

	public @Nullable Instant getRetiredAt() {
		return retiredAt;
	}

	public @Nullable UUID getRetiredByStaffId() {
		return retiredByStaffId;
	}

	public @Nullable String getRetirementReason() {
		return retirementReason;
	}

	public UUID getCreatedByStaffId() {
		return createdByStaffId;
	}

}
