package com.homeservice.api.assignment;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * SPI: the providers a customer marked preferred (Design §6.4; assignment.yaml CONTINUITY, Q16),
 * which the customer module implements once it exists (P1.R1). Every bean is asked and their
 * answers are combined; without one, nobody is preferred.
 */
public interface PreferredProviderSource {

	/** Those of {@code providerIds} that {@code customerId} marked preferred, in the caller's market. */
	Set<UUID> preferredProviders(UUID customerId, Collection<UUID> providerIds);

}
