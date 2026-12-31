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
 * The certification path of one skill of the market (training.yaml CertificationPath): which
 * modules each of its levels requires, as one JSON document, and the path version, which every
 * replacement increments. A skill without a row has no path (path version 0).
 */
@Entity
@Table(name = "training_certification_paths")
public class CertificationPathEntity extends MarketScopedEntity {

	@Column(name = "skill_code", nullable = false, updatable = false)
	private String skillCode;

	@Column(name = "path_version", nullable = false)
	private int pathVersion;

	@Column(name = "levels", nullable = false)
	private String levels;

	@Column(name = "illustrative", nullable = false)
	private boolean illustrative;

	@Column(name = "note")
	private @Nullable String note;

	@Column(name = "updated_by_staff_id", nullable = false)
	private UUID updatedByStaffId;

	protected CertificationPathEntity() {
		this.skillCode = "";
		this.levels = "[]";
		this.updatedByStaffId = new UUID(0, 0);
	}

	/** The skill's first path, version 1. */
	public CertificationPathEntity(String skillCode, String levels, @Nullable String note, UUID updatedByStaffId) {
		this.skillCode = Objects.requireNonNull(skillCode, "skillCode");
		this.pathVersion = 1;
		this.levels = Objects.requireNonNull(levels, "levels");
		this.note = note;
		this.updatedByStaffId = Objects.requireNonNull(updatedByStaffId, "updatedByStaffId");
	}

	/** Replaces the levels as the next path version. A path set by staff is the market's own. */
	public void replace(String levels, @Nullable String note, UUID updatedByStaffId) {
		this.levels = Objects.requireNonNull(levels, "levels");
		this.note = note;
		this.updatedByStaffId = Objects.requireNonNull(updatedByStaffId, "updatedByStaffId");
		this.illustrative = false;
		this.pathVersion++;
	}

	public UUID id() {
		return Objects.requireNonNull(getId(), "id");
	}

	public String getSkillCode() {
		return skillCode;
	}

	public int getPathVersion() {
		return pathVersion;
	}

	public String getLevels() {
		return levels;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

	public @Nullable String getNote() {
		return note;
	}

	public UUID getUpdatedByStaffId() {
		return updatedByStaffId;
	}

	public Instant updatedAt() {
		return Objects.requireNonNull(getUpdatedAt(), "updatedAt");
	}

}
