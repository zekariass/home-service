package com.homeservice.api.provider.persistence;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.ProviderActor;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** A skill a provider holds, with the certification level reached (Design §7.2, §7.4). */
@Entity
@Table(name = "provider_skills")
public class ProviderSkillEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "skill_code", nullable = false, updatable = false)
	private String skillCode;

	@Column(name = "category_code", nullable = false, updatable = false)
	private String categoryCode;

	@Column(name = "certification_level")
	private @Nullable String certificationLevel;

	@Enumerated(EnumType.STRING)
	@Column(name = "recorded_by_type", nullable = false)
	private ProviderActor.@Nullable Type recordedByType;

	@Column(name = "recorded_by_staff_id")
	private @Nullable UUID recordedByStaffId;

	@Column(name = "recorded_at", nullable = false)
	private Instant recordedAt;

	protected ProviderSkillEntity() {
		this.providerId = new UUID(0, 0);
		this.skillCode = "";
		this.categoryCode = "";
		this.recordedAt = Instant.EPOCH;
	}

	public ProviderSkillEntity(UUID providerId, String skillCode, String categoryCode,
			@Nullable String certificationLevel, ProviderActor recordedBy, Instant recordedAt) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.skillCode = Objects.requireNonNull(skillCode, "skillCode");
		this.categoryCode = Objects.requireNonNull(categoryCode, "categoryCode");
		this.recordedAt = recordedAt;
		changeLevel(certificationLevel, recordedBy, recordedAt);
	}

	public void changeLevel(@Nullable String certificationLevel, ProviderActor recordedBy, Instant recordedAt) {
		this.certificationLevel = certificationLevel;
		this.recordedByType = recordedBy.type();
		this.recordedByStaffId = recordedBy.staffId();
		this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public String getSkillCode() {
		return skillCode;
	}

	public String getCategoryCode() {
		return categoryCode;
	}

	public @Nullable String getCertificationLevel() {
		return certificationLevel;
	}

	public ProviderActor getRecordedBy() {
		return ActorColumns.of(recordedByType, recordedByStaffId);
	}

	public Instant getRecordedAt() {
		return recordedAt;
	}

}
