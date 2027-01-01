package com.homeservice.api.support;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.PipelineStage;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.support.persistence.SafeguardingConfigurationRepository;
import com.homeservice.api.support.persistence.SafeguardingRequirementItemEntity;
import com.homeservice.api.support.persistence.SafeguardingRequirementSetEntity;
import com.homeservice.api.support.persistence.SafeguardingSettingsEntity;

/**
 * The market's safeguarding requirements (support.yaml {@code getAdminSafeguardingRequirements}),
 * seeded by migration and read only. Works in the caller's market scope.
 */
@Service
public class SafeguardingRequirements {

	private final SafeguardingConfigurationRepository configuration;

	SafeguardingRequirements(SafeguardingConfigurationRepository configuration) {
		this.configuration = configuration;
	}

	/**
	 * The market's requirements; empty when the market has no safeguarding configuration, and then
	 * nobody is cleared (fail closed).
	 */
	@Transactional(readOnly = true)
	public Optional<SafeguardingRequirementsView> current() {
		MarketScope.require();
		Optional<SafeguardingSettingsEntity> settings = this.configuration.findSettings();
		if (settings.isEmpty()) {
			return Optional.empty();
		}
		Map<UUID, List<SafeguardingRequirementsView.Item>> items = this.configuration.findItems()
			.stream()
			.collect(Collectors.groupingBy(SafeguardingRequirementItemEntity::getSetId,
					Collectors.mapping(SafeguardingRequirements::item, Collectors.toList())));
		List<SafeguardingRequirementSetEntity> sets = this.configuration.findSets();
		List<SafeguardingRequirementsView.RequirementSet> tiers = sets.stream()
			.filter(set -> set.getRiskTierCode() != null)
			.map(set -> set(set, items))
			.toList();
		List<SafeguardingRequirementsView.RequirementSet> overrides = sets.stream()
			.filter(set -> set.getServiceCode() != null)
			.map(set -> set(set, items))
			.toList();
		SafeguardingSettingsEntity found = settings.get();
		return Optional.of(new SafeguardingRequirementsView(found.getRequirementsVersion(), tiers, overrides,
				found.getAccessLogRetentionMonths(), found.isAccessLogRetentionIllustrative(),
				found.getInPersonFirstPlacementCategoryCodes(), found.getClearanceLapseReminderDays()));
	}

	private static SafeguardingRequirementsView.RequirementSet set(SafeguardingRequirementSetEntity set,
			Map<UUID, List<SafeguardingRequirementsView.Item>> items) {
		return new SafeguardingRequirementsView.RequirementSet(set.getRiskTierCode(), set.getServiceCode(),
				items.getOrDefault(set.id(), List.of()), set.isIllustrative());
	}

	private static SafeguardingRequirementsView.Item item(SafeguardingRequirementItemEntity item) {
		String stage = item.getProviderStage();
		return new SafeguardingRequirementsView.Item(item.getCode(), SafeguardingRequirementKind.valueOf(item.getKind()),
				(stage != null) ? PipelineStage.valueOf(stage) : null, item.getTrainingModuleCode(),
				item.getReverifyAfterMonths(), item.getReviewedVisitCount(), item.getReviewDueHoursAfterVisit(),
				item.getReviewOverdueBlockHours(), item.isIllustrative());
	}

}
