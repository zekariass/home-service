package com.homeservice.api.assignment;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * SPI: which providers may not be sent to a household (assignment.yaml, MODULE DEPENDENCIES, Q16):
 * the customer asked not to be sent them again (Design §6.4, the customer module, P1.R1), or the
 * safeguarding officer upheld an unsafe-household flag (§12.3, the support module, P1.G3). Both
 * reach assignment as the one blocker HOUSEHOLD_BLOCK, which never says which. Every bean is asked
 * and their answers are combined; without one, nobody has HOUSEHOLD_BLOCK.
 */
public interface HouseholdBlockSource {

	/** Those of {@code providerIds} who may not be sent to {@code customerId}'s household, in the caller's market. */
	Set<UUID> blockedProviders(UUID customerId, Collection<UUID> providerIds);

}
