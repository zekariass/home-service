package com.homeservice.api.training.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * A published version of a module, exactly as published (training.yaml AdminTrainingModuleVersion).
 * It never changes: every column is set once.
 */
@Entity
@Table(name = "training_module_versions")
public class TrainingModuleVersionEntity extends MarketScopedEntity {

	@Column(name = "module_id", nullable = false, updatable = false)
	private UUID moduleId;

	@Column(name = "version_number", nullable = false, updatable = false)
	private int versionNumber;

	@Column(name = "content", nullable = false, updatable = false)
	private String content;

	@Column(name = "pass_mark_percent", updatable = false)
	private @Nullable Integer passMarkPercent;

	@Column(name = "published_at", nullable = false, updatable = false)
	private Instant publishedAt;

	@Column(name = "published_by_staff_id", nullable = false, updatable = false)
	private UUID publishedByStaffId;

	@Column(name = "note", updatable = false)
	private @Nullable String note;

	protected TrainingModuleVersionEntity() {
		this.moduleId = new UUID(0, 0);
		this.content = "";
		this.publishedAt = Instant.EPOCH;
		this.publishedByStaffId = new UUID(0, 0);
	}

	public TrainingModuleVersionEntity(UUID moduleId, int versionNumber, String content,
			@Nullable Integer passMarkPercent, Instant publishedAt, UUID publishedByStaffId, @Nullable String note) {
		this.moduleId = Objects.requireNonNull(moduleId, "moduleId");
		this.versionNumber = versionNumber;
		this.content = Objects.requireNonNull(content, "content");
		this.passMarkPercent = passMarkPercent;
		this.publishedAt = Objects.requireNonNull(publishedAt, "publishedAt");
		this.publishedByStaffId = Objects.requireNonNull(publishedByStaffId, "publishedByStaffId");
		this.note = note;
	}

	public UUID getModuleId() {
		return moduleId;
	}

	public int getVersionNumber() {
		return versionNumber;
	}

	public String getContent() {
		return content;
	}

	public @Nullable Integer getPassMarkPercent() {
		return passMarkPercent;
	}

	public Instant getPublishedAt() {
		return publishedAt;
	}

	public UUID getPublishedByStaffId() {
		return publishedByStaffId;
	}

	public @Nullable String getNote() {
		return note;
	}

}
