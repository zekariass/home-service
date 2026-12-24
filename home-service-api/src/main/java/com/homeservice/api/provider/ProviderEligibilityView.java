package com.homeservice.api.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Whether a provider record meets a service's requirements now, with every reason it does not
 * (Design §8.1). Coverage, distance, availability, holds and workload are assignment's.
 * @param eligibleUntil when eligible: the last day it holds, the earliest {@code validUntil} of
 * the checks it rests on; absent when nothing expires, or when it depends on a vetting check the
 * caller may not see
 */
public record ProviderEligibilityView(UUID providerId, String serviceCode, String categoryCode, String riskTierCode,
		boolean eligible, List<EligibilityReason> reasons, @Nullable LocalDate eligibleUntil, Instant checkedAt,
		List<WithheldSection> withheld) {
}
