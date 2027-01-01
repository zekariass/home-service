package com.homeservice.api.support;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.provider.PipelineStage;

/**
 * The market's safeguarding requirements (support.yaml SafeguardingRequirements): a set per risk
 * tier, the service overrides, and the access-log retention. Seeded configuration, every value
 * ILLUSTRATIVE (Q2, Q3, Q4, Q7, Q10).
 * @param accessLogRetentionMonths null: kept, nothing deletes entries (Q10)
 * @param inPersonFirstPlacementCategoryCodes the categories whose placements need their first
 * meet-and-greet of a provider with a household held in person (Q6, register S0-C)
 * @param clearanceLapseReminderDays how many days before a check lapses by time the provider is
 * reminded (owner decision 2027-01-01, ILLUSTRATIVE); null: no reminder
 */
public record SafeguardingRequirementsView(int version, List<RequirementSet> riskTiers,
		List<RequirementSet> serviceOverrides, @Nullable Integer accessLogRetentionMonths,
		boolean accessLogRetentionIllustrative, List<String> inPersonFirstPlacementCategoryCodes,
		@Nullable Integer clearanceLapseReminderDays) {

	public SafeguardingRequirementsView {
		riskTiers = List.copyOf(riskTiers);
		serviceOverrides = List.copyOf(serviceOverrides);
		inPersonFirstPlacementCategoryCodes = List.copyOf(inPersonFirstPlacementCategoryCodes);
	}

	/**
	 * The set that applies to a service: its override, else its risk tier's; empty when neither
	 * exists, and then nobody is cleared (fail closed).
	 */
	public Optional<RequirementSet> forService(String serviceCode, String riskTierCode) {
		return this.serviceOverrides.stream()
			.filter(set -> serviceCode.equals(set.serviceCode()))
			.findFirst()
			.or(() -> this.riskTiers.stream().filter(set -> riskTierCode.equals(set.riskTierCode())).findFirst());
	}

	/** A requirement set of a risk tier, or of one service. */
	public record RequirementSet(@Nullable String riskTierCode, @Nullable String serviceCode, List<Item> items,
			boolean illustrative) {

		public RequirementSet {
			items = List.copyOf(items);
		}

		/** The items of one kind. */
		public List<Item> ofKind(SafeguardingRequirementKind kind) {
			return this.items.stream().filter(item -> item.kind() == kind).toList();
		}

	}

	/** Every set, the tiers' and the overrides'. */
	public List<RequirementSet> allSets() {
		List<RequirementSet> all = new java.util.ArrayList<>(this.riskTiers);
		all.addAll(this.serviceOverrides);
		return all;
	}

	/**
	 * One requirement item; the fields of other kinds are null.
	 * @param reviewOverdueBlockHours FIRST_VISIT_REVIEW: hours after a review's due time from which it
	 * blocks the provider's visits with the household while still PENDING (Q7); null counts as 0
	 */
	public record Item(String code, SafeguardingRequirementKind kind, @Nullable PipelineStage providerStage,
			@Nullable String trainingModuleCode, @Nullable Integer reverifyAfterMonths,
			@Nullable Integer reviewedVisitCount, @Nullable Integer reviewDueHoursAfterVisit,
			@Nullable Integer reviewOverdueBlockHours, boolean illustrative) {

	}

}
