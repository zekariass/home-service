package com.homeservice.api.provider;

import java.util.List;

import com.homeservice.api.markets.LocalizedName;

/**
 * The market's provider configuration, seeded by migration: requirement sets per risk tier, skills
 * and their certification levels, and the expiry warning window (Q4, Q6, Q7, Q8; illustrative).
 */
public record ProviderRequirementsView(int documentExpiryWarningDays, boolean documentExpiryWarningDaysIllustrative,
		List<RiskTierRequirement> riskTiers, List<SkillDefinition> skills) {

	/** The checks a risk tier requires in the market, in pipeline order. */
	public record RiskTierRequirement(String riskTierCode, List<PipelineStage> requiredStages,
			boolean vettingApprovalRequired, boolean illustrative) {
	}

	/** A skill the market recognises, the category it qualifies for, and its levels, lowest first. */
	public record SkillDefinition(String code, String categoryCode, List<LocalizedName> names,
			List<CertificationLevel> certificationLevels, boolean illustrative) {
	}

	public record CertificationLevel(String code, List<LocalizedName> names) {
	}

}
