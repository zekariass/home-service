package com.homeservice.api.provider;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries.NameRow;
import com.homeservice.api.provider.persistence.ProviderQueries.RequirementSetRow;
import com.homeservice.api.provider.persistence.ProviderQueries.SettingsRow;
import com.homeservice.api.provider.persistence.ProviderSkillEntity;
import com.homeservice.api.provider.persistence.ProviderSkillRepository;
import com.homeservice.api.provider.persistence.StageRecordEntity;

/**
 * Whether a provider record meets a service's requirements (Design §8.1, §3.2; provider.yaml,
 * "Activation and eligibility"), and the market's requirements themselves. The provider-record part
 * of assignment's candidate search: a provider is eligible for a service when they are ACTIVE,
 * activated for its category, hold a skill of that category, and every check its risk tier
 * requires is satisfied. Coverage, distance, availability, holds and workload are assignment's.
 * Works in the caller's market scope.
 */
@Service
public class ProviderEligibilityService {

	private final ProviderRecords records;

	private final ProviderSkillRepository skills;

	private final CatalogueService catalogue;

	ProviderEligibilityService(ProviderRecords records, ProviderSkillRepository skills, CatalogueService catalogue) {
		this.records = records;
		this.skills = skills;
		this.catalogue = catalogue;
	}

	/**
	 * Eligibility for backend callers (assignment, booking): nothing withheld. Never send it to a
	 * client as it is; it may name vetting checks.
	 */
	@Transactional(readOnly = true)
	public ProviderEligibilityView check(UUID providerId, String serviceCode) {
		return check(providerId, serviceCode, ProviderAccess.BACKEND);
	}

	/**
	 * Eligibility as the caller may see it: without {@code provider.view-vetting-details}, a
	 * vetting check's reason carries no stage, and {@code eligibleUntil} is left out when the
	 * service needs a vetting check (Q25).
	 * @throws ProviderNotFoundException if there is no such provider in the market
	 * @throws ProviderInvalidInputException {@code unknown_service} for a service not active in the
	 * market, {@code requirements_not_configured} for a risk tier without a requirement set
	 */
	@Transactional(readOnly = true)
	public ProviderEligibilityView check(UUID providerId, String serviceCode, ProviderAccess access) {
		ProviderEntity provider = this.records.find(providerId);
		ServiceView service;
		try {
			service = this.catalogue.getActiveService(serviceCode);
		}
		catch (ServiceNotFoundException ex) {
			throw new ProviderInvalidInputException("/serviceCode", "unknown_service");
		}
		RequirementSetRow set = this.records.requirementSets().get(service.riskTier().code());
		if (set == null) {
			// OPEN-QUESTION (P1.B0-C, Q4): no requirement set for the tier; nobody is eligible.
			throw new ProviderInvalidInputException("/serviceCode", "requirements_not_configured");
		}
		List<EligibilityReason> reasons = new ArrayList<>();
		if (provider.getStatus() != ProviderStatus.ACTIVE) {
			reasons.add(new EligibilityReason(EligibilityReasonCode.PROVIDER_NOT_ACTIVE, null, null));
		}
		if (!this.records.activeCategoryCodes(providerId).contains(service.categoryCode())) {
			reasons.add(new EligibilityReason(EligibilityReasonCode.CATEGORY_NOT_ACTIVATED, null,
					service.categoryCode()));
		}
		boolean hasSkill = this.skills.findByProviderIdOrderBySkillCodeAsc(providerId)
			.stream()
			.map(ProviderSkillEntity::getCategoryCode)
			.anyMatch(service.categoryCode()::equals);
		if (!hasSkill) {
			reasons.add(new EligibilityReason(EligibilityReasonCode.SKILL_MISSING, null, service.categoryCode()));
		}
		Map<PipelineStage, StageRecordEntity> recorded = this.records.stagesOf(providerId);
		Map<UUID, ProviderDocumentStatus> documentStatuses = this.records.documentStatuses(recorded.values());
		LocalDate today = this.records.today();
		LocalDate eligibleUntil = null;
		boolean dependsOnWithheld = false;
		for (PipelineStage stage : set.requiredStages()) {
			boolean withheld = stage.isVetting() && !access.viewVettingDetails();
			dependsOnWithheld |= withheld;
			StageRecordEntity record = recorded.get(stage);
			if (!ProviderRecords.satisfied(record, documentStatuses, today)) {
				reasons.add(new EligibilityReason(EligibilityReasonCode.CHECK_NOT_SATISFIED, withheld ? null : stage,
						null));
			}
			else if (record.getValidUntil() != null
					&& (eligibleUntil == null || record.getValidUntil().isBefore(eligibleUntil))) {
				eligibleUntil = record.getValidUntil();
			}
		}
		boolean eligible = reasons.isEmpty();
		return new ProviderEligibilityView(providerId, service.code(), service.categoryCode(),
				service.riskTier().code(), eligible, reasons,
				(eligible && !dependsOnWithheld) ? eligibleUntil : null, this.records.now(),
				ProviderRecords.withheldFromRecords(access));
	}

	/** The market's provider configuration (Q4, Q6, Q7, Q8), seeded by migration. */
	@Transactional(readOnly = true)
	public ProviderRequirementsView requirements() {
		SettingsRow settings = this.records.settings();
		List<ProviderRequirementsView.RiskTierRequirement> tiers = this.records.requirementSets()
			.values()
			.stream()
			.map(set -> new ProviderRequirementsView.RiskTierRequirement(set.riskTierCode(), set.requiredStages(),
					set.vettingApprovalRequired(), set.illustrative()))
			.toList();
		List<ProviderRequirementsView.SkillDefinition> skillDefinitions = this.records.skillDefinitions()
			.stream()
			.map(skill -> new ProviderRequirementsView.SkillDefinition(skill.code(), skill.categoryCode(),
					names(skill.names()),
					skill.levels()
						.stream()
						.map(level -> new ProviderRequirementsView.CertificationLevel(level.code(), names(level.names())))
						.toList(),
					skill.illustrative()))
			.toList();
		return new ProviderRequirementsView(settings.documentExpiryWarningDays(), settings.illustrative(), tiers,
				skillDefinitions);
	}

	private static List<LocalizedName> names(List<NameRow> rows) {
		return rows.stream().map(row -> new LocalizedName(row.languageCode(), row.name(), row.needsReview())).toList();
	}

}
