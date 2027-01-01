package com.homeservice.api.support.persistence;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * The market's safeguarding settings (support.yaml SafeguardingRequirements), seeded by migration,
 * every value ILLUSTRATIVE. Read only: a change is a new migration.
 */
@Entity
@Table(name = "safeguarding_settings")
public class SafeguardingSettingsEntity extends MarketScopedEntity {

	@Column(name = "requirements_version", nullable = false, updatable = false)
	private int requirementsVersion;

	@Column(name = "access_log_retention_months", updatable = false)
	private @Nullable Integer accessLogRetentionMonths;

	@Column(name = "access_log_retention_illustrative", nullable = false, updatable = false)
	private boolean accessLogRetentionIllustrative;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "in_person_first_placement_category_codes", nullable = false, updatable = false)
	private List<String> inPersonFirstPlacementCategoryCodes = new ArrayList<>();

	@Column(name = "clearance_lapse_reminder_days", updatable = false)
	private @Nullable Integer clearanceLapseReminderDays;

	@Column(name = "illustrative", nullable = false, updatable = false)
	private boolean illustrative;

	protected SafeguardingSettingsEntity() {
	}

	public int getRequirementsVersion() {
		return requirementsVersion;
	}

	public @Nullable Integer getAccessLogRetentionMonths() {
		return accessLogRetentionMonths;
	}

	public boolean isAccessLogRetentionIllustrative() {
		return accessLogRetentionIllustrative;
	}

	public List<String> getInPersonFirstPlacementCategoryCodes() {
		return List.copyOf(inPersonFirstPlacementCategoryCodes);
	}

	public @Nullable Integer getClearanceLapseReminderDays() {
		return clearanceLapseReminderDays;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

}
