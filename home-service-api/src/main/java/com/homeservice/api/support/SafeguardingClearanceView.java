package com.homeservice.api.support;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A provider's safeguarding clearance for a service and, for MEET_AND_GREET, a household (support.yaml
 * SafeguardingClearance): each PROVIDER_CHECK, TRAINING_MODULE and MEET_AND_GREET item MET, NOT_MET or
 * NOT_EVALUATED, checked now from stored data. {@code met} only when the requirements are configured
 * and every item is MET. Names vetting checks: the web layer withholds PROVIDER_CHECK items without
 * {@code provider.view-vetting-details}.
 * @param requirementsVersion the configuration version, 0 when the market has none
 */
public record SafeguardingClearanceView(UUID providerId, String serviceCode, String riskTierCode,
		@Nullable UUID customerId, int requirementsVersion, boolean requirementsConfigured, boolean met,
		List<Item> items, Instant checkedAt) {

	public SafeguardingClearanceView {
		items = List.copyOf(items);
	}

	/** One item: its status, and why it is not met. */
	public record Item(String code, SafeguardingRequirementKind kind, SafeguardingItemStatus status,
			@Nullable SafeguardingClearanceReason reason, @Nullable LocalDate validUntil,
			@Nullable UUID meetAndGreetId) {

		static Item met(SafeguardingRequirementsView.Item item, @Nullable LocalDate validUntil,
				@Nullable UUID meetAndGreetId) {
			return new Item(item.code(), item.kind(), SafeguardingItemStatus.MET, null, validUntil, meetAndGreetId);
		}

		static Item notMet(SafeguardingRequirementsView.Item item, SafeguardingClearanceReason reason) {
			return new Item(item.code(), item.kind(), SafeguardingItemStatus.NOT_MET, reason, null, null);
		}

		boolean isMet() {
			return this.status == SafeguardingItemStatus.MET;
		}

	}

}
