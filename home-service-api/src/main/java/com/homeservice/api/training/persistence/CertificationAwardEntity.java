package com.homeservice.api.training.persistence;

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

import com.homeservice.api.shared.persistence.MarketScopedEntity;
import com.homeservice.api.training.CertificationAwardStatus;

/**
 * A certification level a provider earned for a skill through training (training.yaml
 * CertificationAward), made by the system, and the completions it rests on (their IDs, as a JSON
 * array). Revoked by staff or expired by the system; its status changes only through the award
 * lifecycle.
 */
@Entity
@Table(name = "training_certification_awards")
public class CertificationAwardEntity extends MarketScopedEntity {

	@Column(name = "provider_id", nullable = false, updatable = false)
	private UUID providerId;

	@Column(name = "skill_code", nullable = false, updatable = false)
	private String skillCode;

	@Column(name = "level_code", nullable = false, updatable = false)
	private String levelCode;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private CertificationAwardStatus status;

	@Column(name = "awarded_at", nullable = false, updatable = false)
	private Instant awardedAt;

	@Column(name = "path_version", nullable = false, updatable = false)
	private int pathVersion;

	@Column(name = "completion_ids", nullable = false, updatable = false)
	private String completionIds;

	@Column(name = "applied_to_provider_record", nullable = false)
	private boolean appliedToProviderRecord;

	@Column(name = "expires_on", updatable = false)
	private @Nullable LocalDate expiresOn;

	@Column(name = "ended_at")
	private @Nullable Instant endedAt;

	@Column(name = "ended_by_staff_id")
	private @Nullable UUID endedByStaffId;

	@Column(name = "end_reason")
	private @Nullable String endReason;

	protected CertificationAwardEntity() {
		this.providerId = new UUID(0, 0);
		this.skillCode = "";
		this.levelCode = "";
		this.status = CertificationAwardStatus.ACTIVE;
		this.awardedAt = Instant.EPOCH;
		this.completionIds = "[]";
	}

	public CertificationAwardEntity(UUID providerId, String skillCode, String levelCode, Instant awardedAt,
			int pathVersion, String completionIds, @Nullable LocalDate expiresOn) {
		this.providerId = Objects.requireNonNull(providerId, "providerId");
		this.skillCode = Objects.requireNonNull(skillCode, "skillCode");
		this.levelCode = Objects.requireNonNull(levelCode, "levelCode");
		this.status = CertificationAwardStatus.ACTIVE;
		this.awardedAt = Objects.requireNonNull(awardedAt, "awardedAt");
		this.pathVersion = pathVersion;
		this.completionIds = Objects.requireNonNull(completionIds, "completionIds");
		this.expiresOn = expiresOn;
	}

	/** Whether the award raised the provider record's level, known once the level is applied. */
	public void applied(boolean applied) {
		this.appliedToProviderRecord = applied;
	}

	/** The facts of a revocation; the status changes through the lifecycle. */
	public void revoked(Instant at, UUID staffId, String reason) {
		this.endedAt = Objects.requireNonNull(at, "at");
		this.endedByStaffId = Objects.requireNonNull(staffId, "staffId");
		this.endReason = Objects.requireNonNull(reason, "reason");
	}

	/** The facts of an expiry; the status changes through the lifecycle. */
	public void expired(Instant at) {
		this.endedAt = Objects.requireNonNull(at, "at");
	}

	/** For the award lifecycle only. */
	public void changeStatus(CertificationAwardStatus status) {
		this.status = Objects.requireNonNull(status, "status");
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public UUID getProviderId() {
		return providerId;
	}

	public String getSkillCode() {
		return skillCode;
	}

	public String getLevelCode() {
		return levelCode;
	}

	public CertificationAwardStatus getStatus() {
		return status;
	}

	public Instant getAwardedAt() {
		return awardedAt;
	}

	public int getPathVersion() {
		return pathVersion;
	}

	public String getCompletionIds() {
		return completionIds;
	}

	public boolean isAppliedToProviderRecord() {
		return appliedToProviderRecord;
	}

	public @Nullable LocalDate getExpiresOn() {
		return expiresOn;
	}

	public @Nullable Instant getEndedAt() {
		return endedAt;
	}

	public @Nullable UUID getEndedByStaffId() {
		return endedByStaffId;
	}

	public @Nullable String getEndReason() {
		return endReason;
	}

}
