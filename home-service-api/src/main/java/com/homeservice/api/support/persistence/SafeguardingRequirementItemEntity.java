package com.homeservice.api.support.persistence;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.persistence.MarketScopedEntity;

/** One item of a requirement set. Seeded, read only. */
@Entity
@Table(name = "safeguarding_requirement_items")
public class SafeguardingRequirementItemEntity extends MarketScopedEntity {

	@Column(name = "set_id", nullable = false, updatable = false)
	private UUID setId;

	@Column(name = "code", nullable = false, updatable = false)
	private String code;

	@Column(name = "kind", nullable = false, updatable = false)
	private String kind;

	@Column(name = "provider_stage", updatable = false)
	private @Nullable String providerStage;

	@Column(name = "training_module_code", updatable = false)
	private @Nullable String trainingModuleCode;

	@Column(name = "reverify_after_months", updatable = false)
	private @Nullable Integer reverifyAfterMonths;

	@Column(name = "reviewed_visit_count", updatable = false)
	private @Nullable Integer reviewedVisitCount;

	@Column(name = "review_overdue_block_hours", updatable = false)
	private @Nullable Integer reviewOverdueBlockHours;

	@Column(name = "review_due_hours_after_visit", updatable = false)
	private @Nullable Integer reviewDueHoursAfterVisit;

	@Column(name = "sort_order", nullable = false, updatable = false)
	private int sortOrder;

	@Column(name = "illustrative", nullable = false, updatable = false)
	private boolean illustrative;

	protected SafeguardingRequirementItemEntity() {
	}

	public UUID getSetId() {
		return setId;
	}

	public String getCode() {
		return code;
	}

	public String getKind() {
		return kind;
	}

	public @Nullable String getProviderStage() {
		return providerStage;
	}

	public @Nullable String getTrainingModuleCode() {
		return trainingModuleCode;
	}

	public @Nullable Integer getReverifyAfterMonths() {
		return reverifyAfterMonths;
	}

	public @Nullable Integer getReviewedVisitCount() {
		return reviewedVisitCount;
	}

	public @Nullable Integer getReviewDueHoursAfterVisit() {
		return reviewDueHoursAfterVisit;
	}

	public @Nullable Integer getReviewOverdueBlockHours() {
		return reviewOverdueBlockHours;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public boolean isIllustrative() {
		return illustrative;
	}

}
