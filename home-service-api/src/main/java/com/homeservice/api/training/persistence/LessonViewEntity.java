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
 * A lesson a provider has viewed, for progress only (training.yaml Q10): one row per provider,
 * module and lesson, which keeps its first record.
 */
@Entity
@Table(name = "training_lesson_views")
public class LessonViewEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "module_id", nullable = false, updatable = false)
	private UUID moduleId;

	@Column(name = "lesson_id", nullable = false, updatable = false)
	private String lessonId;

	@Column(name = "module_version", nullable = false, updatable = false)
	private int moduleVersion;

	@Column(name = "viewed_at", updatable = false)
	private @Nullable Instant viewedAt;

	@Column(name = "received_at", nullable = false, updatable = false)
	private Instant receivedAt;

	protected LessonViewEntity() {
		this.providerId = new UUID(0, 0);
		this.moduleId = new UUID(0, 0);
		this.lessonId = "";
		this.receivedAt = Instant.EPOCH;
	}

	public LessonViewEntity(UUID providerId, UUID moduleId, String lessonId, int moduleVersion,
			@Nullable Instant viewedAt, Instant receivedAt) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.moduleId = Objects.requireNonNull(moduleId, "moduleId");
		this.lessonId = Objects.requireNonNull(lessonId, "lessonId");
		this.moduleVersion = moduleVersion;
		this.viewedAt = viewedAt;
		this.receivedAt = Objects.requireNonNull(receivedAt, "receivedAt");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public UUID getModuleId() {
		return moduleId;
	}

	public String getLessonId() {
		return lessonId;
	}

	public int getModuleVersion() {
		return moduleVersion;
	}

	public @Nullable Instant getViewedAt() {
		return viewedAt;
	}

	public Instant getReceivedAt() {
		return receivedAt;
	}

}
