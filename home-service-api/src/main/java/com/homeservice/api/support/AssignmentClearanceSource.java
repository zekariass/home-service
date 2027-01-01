package com.homeservice.api.support;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.assignment.SafeguardingClearanceSource;

/**
 * The support module's answer to assignment's safeguarding SPI (support.yaml, MODULE DEPENDENCIES):
 * the same clearance as {@code getAdminProviderSafeguardingClearance}, for many providers at once
 * ({@link SafeguardingClearances#verdicts}).
 */
@Component
class AssignmentClearanceSource implements SafeguardingClearanceSource {

	private final SafeguardingClearances clearances;

	AssignmentClearanceSource(SafeguardingClearances clearances) {
		this.clearances = clearances;
	}

	@Override
	public Map<UUID, Verdict> verdicts(String serviceCode, String recordedRiskTierCode, @Nullable UUID customerId,
			boolean forPlacement, Collection<UUID> providerIds) {
		return this.clearances.verdicts(serviceCode, recordedRiskTierCode, customerId, forPlacement, providerIds);
	}

	@Override
	public Set<UUID> heldFromNewWork(Collection<UUID> providerIds) {
		return this.clearances.heldFromNewWork(providerIds);
	}

}
