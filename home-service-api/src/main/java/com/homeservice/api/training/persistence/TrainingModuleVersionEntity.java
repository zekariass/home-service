package com.homeservice.api.training.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A published version of a module, exactly as published (training.yaml AdminTrainingModuleVersion).
 * It never changes: every column is set once.
 */
@Entity
@Table(name = "training_module_versions")
public class TrainingModuleVersionEntity extends MarketScopedEntity {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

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

	/** The languages a native speaker reviewed, a JSON array of codes (Q12). */
	@Column(name = "reviewed_languages", nullable = false, updatable = false)
	private String reviewedLanguages;

	protected TrainingModuleVersionEntity() {
		this.moduleId = new UUID(0, 0);
		this.content = "";
		this.publishedAt = Instant.EPOCH;
		this.publishedByStaffId = new UUID(0, 0);
		this.reviewedLanguages = "[]";
	}

	public TrainingModuleVersionEntity(UUID moduleId, int versionNumber, String content,
			@Nullable Integer passMarkPercent, Instant publishedAt, UUID publishedByStaffId, @Nullable String note,
			List<String> reviewedLanguages) {
		this.moduleId = Objects.requireNonNull(moduleId, "moduleId");
		this.versionNumber = versionNumber;
		this.content = Objects.requireNonNull(content, "content");
		this.passMarkPercent = passMarkPercent;
		this.publishedAt = Objects.requireNonNull(publishedAt, "publishedAt");
		this.publishedByStaffId = Objects.requireNonNull(publishedByStaffId, "publishedByStaffId");
		this.note = note;
		this.reviewedLanguages = MAPPER.writeValueAsString(reviewedLanguages.stream().sorted().distinct().toList());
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

	/** The languages a native speaker reviewed for this version, in code order (Q12). */
	public List<String> reviewedLanguages() {
		return MAPPER.readValue(this.reviewedLanguages, new TypeReference<List<String>>() {
		});
	}

}
