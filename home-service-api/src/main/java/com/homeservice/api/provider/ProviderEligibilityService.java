package com.homeservice.api.provider;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceNotFoundException;
import com.homeservice.api.catalogue.ServiceSummaryView;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.markets.LocalizedName;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.ProviderQueries.NameRow;
import com.homeservice.api.provider.persistence.ProviderQueries.RequirementSetRow;
import com.homeservice.api.provider.persistence.ProviderQueries.SettingsRow;
import com.homeservice.api.provider.persistence.ProviderSkillEntity;
import com.homeservice.api.provider.persistence.ProviderSkillRepository;
import com.homeservice.api.provider.persistence.StageRecordEntity;
import com.homeservice.api.shared.statemachine.Actor;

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
		return check(providerId, serviceCode, ProviderAccess.BACKEND, null);
	}

	/**
	 * Eligibility as the caller may see it: without {@code provider.view-vetting-details}, a
	 * vetting check's reason carries no stage, and {@code eligibleUntil} is left out when the
	 * service needs a vetting check (Q25). With that permission, a result for a service that needs
	 * a vetting check includes vetting details, and is recorded in the AuditLog as an access by
	 * {@code viewer} (provider.yaml, "Audit"; none for backend callers, whose viewer is null).
	 * <p>
	 * Fail-closed: a risk tier without a requirement set in the market makes nobody eligible for
	 * its services, and is refused with {@code requirements_not_configured} rather than answered
	 * as "not eligible" (OPEN-QUESTION Q4). Backend callers (assignment) get the same exception and
	 * treat it as "no candidate".
	 * @throws ProviderNotFoundException if there is no such provider in the market
	 * @throws ProviderInvalidInputException {@code unknown_service} for a service not active in the
	 * market, {@code requirements_not_configured} for a risk tier without a requirement set
	 */
	@Transactional
	public ProviderEligibilityView check(UUID providerId, String serviceCode, ProviderAccess access,
			@Nullable Actor viewer) {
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
		Evaluation evaluation = evaluate(provider, service.categoryCode(), set, access);
		boolean eligible = evaluation.reasons().isEmpty();
		if (viewer != null && access.viewVettingDetails()
				&& set.requiredStages().stream().anyMatch(PipelineStage::isVetting)) {
			this.records.recordAccess(viewer, "provider.vetting-details.read", ProviderLifecycle.RECORD_TYPE, providerId,
					Map.of("section", WithheldSection.VETTING_DETAILS.name(), "serviceCode", service.code()));
		}
		return new ProviderEligibilityView(providerId, service.code(), service.categoryCode(),
				service.riskTier().code(), eligible, evaluation.reasons(),
				(eligible && !evaluation.dependsOnWithheld()) ? evaluation.eligibleUntil() : null, this.records.now(),
				ProviderRecords.withheldFromRecords(access));
	}

	/**
	 * Whether the provider is eligible for the service now, for backend callers that hold a
	 * transaction (assignment's re-checks and staff views): the same rules as
	 * {@link #check(UUID, String)}, answered fail-closed instead of refused. A provider the market
	 * does not have, a service not active in the market ({@code unknown_service}) and a risk tier
	 * without a requirement set ({@code requirements_not_configured}, OPEN-QUESTION Q4) are all
	 * {@code false}.
	 * <p>
	 * It throws no business exception, so it joins the caller's transaction on the caller's
	 * connection without marking it rollback-only, and needs no transaction (or connection) of its
	 * own. Only an infrastructure failure gets through. Records no access in the AuditLog.
	 */
	@Transactional(readOnly = true)
	public boolean isEligible(UUID providerId, String serviceCode) {
		Optional<ProviderEntity> provider = this.records.findOptional(providerId);
		if (provider.isEmpty()) {
			return false;
		}
		Optional<ServiceSummaryView> service = this.catalogue.findActiveServices(null, null)
			.stream()
			.filter(candidate -> candidate.code().equals(serviceCode))
			.findFirst();
		if (service.isEmpty()) {
			return false;
		}
		RequirementSetRow set = this.records.requirementSets().get(service.get().riskTierCode());
		if (set == null) {
			// OPEN-QUESTION (P1.B0-C, Q4): no requirement set for the tier; nobody is eligible.
			return false;
		}
		return evaluate(provider.get(), service.get().categoryCode(), set, ProviderAccess.BACKEND).reasons()
			.isEmpty();
	}

	/**
	 * The latest outcome of each of these checks of the provider, for backend callers (support's
	 * safeguarding clearance, support.yaml PROVIDER_CHECK): satisfied now by the same rule as
	 * eligibility, with the time it was recorded. A stage without an outcome is not satisfied. Empty
	 * for a provider the market does not have. Records no access in the AuditLog; never send it to a
	 * client as it is.
	 */
	@Transactional(readOnly = true)
	public Map<PipelineStage, RecordedCheckView> recordedChecks(UUID providerId, Collection<PipelineStage> stages) {
		if (this.records.findOptional(providerId).isEmpty()) {
			return Map.of();
		}
		Map<PipelineStage, StageRecordEntity> recorded = this.records.stagesOf(providerId);
		Map<UUID, ProviderDocumentStatus> documentStatuses = this.records.documentStatuses(recorded.values());
		LocalDate today = this.records.today();
		Map<PipelineStage, RecordedCheckView> checks = new EnumMap<>(PipelineStage.class);
		for (PipelineStage stage : stages) {
			StageRecordEntity record = recorded.get(stage);
			checks.put(stage, (record == null) ? new RecordedCheckView(stage, false, null, null)
					: new RecordedCheckView(stage, ProviderRecords.satisfied(record, documentStatuses, today),
							record.getRecordedAt(), record.getValidUntil()));
		}
		return checks;
	}

	/** What a provider record lacks for a service of {@code categoryCode} under {@code set}. */
	private Evaluation evaluate(ProviderEntity provider, String categoryCode, RequirementSetRow set,
			ProviderAccess access) {
		UUID providerId = provider.id();
		List<EligibilityReason> reasons = new ArrayList<>();
		if (provider.getStatus() != ProviderStatus.ACTIVE) {
			reasons.add(new EligibilityReason(EligibilityReasonCode.PROVIDER_NOT_ACTIVE, null, null));
		}
		if (!this.records.activeCategoryCodes(providerId).contains(categoryCode)) {
			reasons.add(new EligibilityReason(EligibilityReasonCode.CATEGORY_NOT_ACTIVATED, null, categoryCode));
		}
		boolean hasSkill = this.skills.findByProviderIdOrderBySkillCodeAsc(providerId)
			.stream()
			.map(ProviderSkillEntity::getCategoryCode)
			.anyMatch(categoryCode::equals);
		if (!hasSkill) {
			reasons.add(new EligibilityReason(EligibilityReasonCode.SKILL_MISSING, null, categoryCode));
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
		return new Evaluation(reasons, eligibleUntil, dependsOnWithheld);
	}

	private record Evaluation(List<EligibilityReason> reasons, @Nullable LocalDate eligibleUntil,
			boolean dependsOnWithheld) {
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
